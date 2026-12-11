# 단계 3 — 출고 쪽이 느려지거나 실패하면 결제 완료까지 같이 실패함

> 단계 3 작업이 끝난 뒤에 연다. 리뷰어(AI)는 사용자가 이 단계의 리뷰·힌트·공개를 요청했을 때만 읽는다.

## 심어 둔 원인
- 위치: `PaymentService.approve`가 하나의 `@Transactional` 안에서 순서대로 한다.
  1. `FakePgClient.approve` — 외부 PG 승인 (DB 롤백과 무관)
  2. `Payment` 저장
  3. 주문 `PAID` 변경
  4. `ShipmentService.createShipment` — 창고가 `SUSPENDED`면 `WAREHOUSE_SUSPENDED` 예외
- 4에서 예외가 나면 2·3은 롤백되지만 1은 그대로 남는다. 고객은 결제 실패 응답(409)을 받았는데 PG에는 승인 내역이 있다(돈이 빠짐). 주문은 `PENDING_PAYMENT`로 남는다.
- 재현: `PATCH /api/warehouses/1/status {"status":"SUSPENDED"}` 후 결제 → 409, `FakePgClient`에 `APPROVED` 거래가 남음, `payment` 테이블은 비어 있음.
- 반대 방향 결합도 있다: `ShipmentService.ship`이 `OrderRepository`로 주문 상태를 직접 바꾼다.
- 외부 PG 호출이 DB 트랜잭션 안에 있어 PG가 느리면 DB 커넥션을 오래 잡는다.

## 해법 방향 (참고)
- 결제 확정(결제 저장 + 주문 PAID)과 출고지시 생성을 트랜잭션으로 분리
- 결제 트랜잭션 안에서 아웃박스 테이블에 "결제 완료" 이벤트를 기록하고, 릴레이가 출고지시를 생성 (창고가 재개되면 재시도)
- 출고지시 생성은 멱등하게 (`shipment.order_id` unique를 이용하거나 이벤트 ID 기록)
- 주문·창고 모듈 경계 정리 (주문이 창고 내부 클래스를 직접 부르지 않게)

## 리뷰 체크포인트
- 이벤트 중복 전달 시 출고지시가 두 번 생기지 않는지
- 출고 완료 → 주문 상태 갱신도 같은 방식으로 분리했는지
- PG 승인 후 DB 저장 실패 시 보상(PG 취소) 처리

## 실제 해결 기록

[PR #8](https://github.com/sshyuny/oms-wms-lab/pull/8)로 머지했다(2026-12-11, 머지 커밋 `6d178f2`). 이전 시도인 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7)(출고 `REQUIRES_NEW` 분리 + 누락 출고 복구 API)은 결제 중 동기 호출이 남아 머지 없이 닫았다. 그 기록은 `bugfix/ship-1/shipment-payment-failure` 브랜치의 이 파일에 있다. 설계 과정의 상세 기록은 `docs/stage-3-outbox.md`에 있다.

### 사용한 방법

- 결제 트랜잭션은 결제 저장·주문 `PAID` 변경·`outbox_event` 기록(`SHIPMENT_CREATION_REQUESTED`, payload `{"orderId": N}`)까지만 처리한다. 출고 직접 호출을 제거했다.
- `ShipmentScheduler`(10초 주기)가 `PENDING` 이벤트를 읽고, 이벤트마다 별도 트랜잭션에서 출고를 생성한 뒤 `PROCESSED`로 바꾼다. 출고 생성과 완료 표시는 같은 트랜잭션에서 커밋한다.
- 실패하면 `attempt_count`·`last_failed_at`을 기록하고 10분 뒤 재시도한다. 6번째 실패에서 `FAILED`로 종료한다. 이벤트 단위로 예외를 잡아 다른 이벤트 처리에 영향을 주지 않는다.
- 이미 출고가 있는 주문의 이벤트는 `ALREADY_PROCESSED`로 종료한다.
- 동시 처리는 이벤트 행을 `PESSIMISTIC_WRITE`로 잠가 다시 조회해 직렬화한다. 잠금 이후 `PENDING`이 아닌 이벤트는 변경하지 않는다. `shipment.order_id` 유니크 제약은 안전장치로 유지한다.
- 검증: 창고 중지 상태 결제 시 수정 전 `409 WAREHOUSE_SUSPENDED`, 수정 후 결제 완료와 이벤트 재시도 대기를 확인했다. 동시 처리(스레드 10개) 출고 1건, 결제 → 릴레이 → 출고 생성 흐름을 통합 테스트로 검증했다. 전체 29개 통과.

### 해법 방향과 다른 점

- 이벤트 의미: 참고 해법은 "결제 완료" 사실 이벤트다. 이번 구현은 "출고 생성 요청"이라는 명령형 이벤트이며, 결제 쪽이 출고 이벤트 리포지토리(`ShipmentEventRepository`)를 직접 호출한다.
- 멱등 처리: 유니크 제약이나 이벤트 ID 기록 대신 이벤트 행 잠금과 상태 검사로 중복 생성을 막는다. 유니크 제약은 마지막 안전장치로만 남겼다.
- 실패 정책: 재시도 간격·횟수 한도·`FAILED`·`ALREADY_PROCESSED` 상태를 추가로 정의했다.
- 모듈 경계 정리는 하지 않았다. `OrderService`는 출고 리포지토리를 직접 조회하고, `ShipmentService.ship()`은 `OrderRepository`로 주문 상태를 직접 바꾼다.

### 리뷰 체크포인트 상태

- 해소: 이벤트 중복 전달 시 출고지시가 두 번 생기지 않는지.
  - 순차 중복은 `ALREADY_PROCESSED`로, 동시 처리는 이벤트 행 잠금으로 막는다. `ShipmentSchedulerDuplicateHandlingTest`, `ShipmentSchedulerConcurrencyTest`로 검증했다.
- 해소: 창고 중지로 출고가 실패해도 결제가 완료되는지. `PaymentApiTest`로 검증했다.
- 여전히 걸림: 출고 완료 → 주문 상태 갱신의 분리. `ShipmentService.ship()`이 같은 트랜잭션에서 주문을 `SHIPPED`로 바꾼다.
- 여전히 걸림: PG 승인 후 DB 저장 실패 시 보상(PG 취소).
  - 창고 중지로 인한 실패 경로는 사라졌지만, PG 승인 후 결제 저장·아웃박스 기록 등 DB 작업이 실패하면 PG 승인만 남는다. 외부 PG 호출이 DB 트랜잭션 안에 있는 구조도 그대로다. 다음 PR에서 정책을 정한다.
- 여전히 걸림(이번 작업으로 생긴 구간): 결제 직후 릴레이가 출고를 만들기 전에 결제 완료 주문을 취소하면 `OrderService.cancelOrder()`가 `SHIPMENT_NOT_FOUND`를 던질 수 있다. 다음 PR에서 확인한다.
- 후속 과제: 결과 저장 전 프로세스 중단이나 리포지토리 안의 DB 예외로 이벤트 트랜잭션이 롤백되면 시도 횟수·`last_failed_at`이 남지 않는다. 결제·아웃박스 동시 롤백 테스트도 다음 PR에서 작성한다.
