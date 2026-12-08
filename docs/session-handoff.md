# 3단계 아웃박스 작업 인수인계

## 목표와 현재 위치

- 이슈: [#6 — 출고 처리가 느려지거나 실패하면 결제 완료까지 영향을 받음](https://github.com/sshyuny/oms-wms-lab/issues/6)
- 결제 시 출고 생성 직접 호출을 아웃박스 처리로 분리한다.
- 작업 목록과 정책·진행 기록: [stage-3-outbox.md](stage-3-outbox.md)
- 1~4단계, 5-1 실패 대응, 5-2 순차 중복 대응을 완료했다. 5-3 동시 실행 정책을 정했고 구현과 검증이 남아 있다.
- 프로세스 중단을 시도 횟수에 반영하는 정책은 다시 논의하기로 했다. 다음 세션에는 맥락을 복원하고 사용자가 선택한 작업부터 이어간다.

## 역할과 읽기 범위

- 먼저 `AGENTS.md`, `README.md`, `docs/project-overview.md`, 이 문서와 작업 목록을 읽고 실제 Git 상태를 대조한다.
- 사용자는 AI와 개념·세부 설계를 논의하지만 최종 설계는 사용자가 결정한다. AI는 리뷰어이며 코드 작성·수정은 구체적인 지시를 받은 뒤 진행한다.
- 맥락 복원 후 현재 상태를 보고하고 사용자의 다음 작업 선택을 기다린다. 선제 구현하거나 이 문서만으로 추가 수정을 허용받았다고 해석하지 않는다.
- 기존 문서에 기록된 읽기 허용 범위는 `DO-NOT-READ/stage-3.md`의 해답·실제 해결 기록까지다. 맥락 복원 목적으로 재열람할 필요는 없으며, 다른 단계 파일과 `base-plan.md`는 읽지 않는다.

## Git 상태 (2026-12-07 확인)

- 브랜치 `bugfix/ship-1/outbox`, 문서 수정 전 HEAD `444835d`. 로컬 원격 추적 브랜치보다 5커밋 앞섰고 작업 트리는 깨끗했다.
- `444835d` 이벤트 한 건 단위 트랜잭션, `b55b72d` 페이로드 실패 테스트의 추가 호출 검증 제거, `8353429` 종료된 이벤트 제외 테스트, `5e88eac` 중복 처리, `017616b` 상태 enum 분리.
- 사용자 작성 코드만 커밋할 때는 공동 작성자 표시를 생략한다. AI가 작성·수정한 코드나 문서가 포함된 커밋에는 표시한다.
- 이전 시도 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7)은 머지 없이 닫혔다. 이전 브랜치 `bugfix/ship-1/shipment-payment-failure`는 보존하기로 했다.

## 확정 정책

- 실패: payload 역직렬화·주문 ID 변환 오류를 포함한 모든 실패에 동일 정책을 적용하고, 한 이벤트가 실패해도 나머지 처리를 계속한다.
- 재시도는 5회까지 허용한다(최초 시도 포함 6회). 현재 구현은 처리 시작 직전 메모리에서 `attempt_count`를 증가시키고 결과와 함께 DB에 저장한다.
- 실패 시 `last_failed_at`을 기록하고 10분 후 재시도한다. 6번째 실패는 `FAILED`로 전환한다. 재시도 대기 조건을 통과한 `PENDING` 이벤트의 저장된 횟수가 6회 이상이면 추가 호출 없이 `FAILED`로 전환한다.
- 중복: `PENDING` 이벤트의 주문에 이미 출고가 있으면 `ALREADY_PROCESSED`로 종료하고 자동 재시도하지 않는다. `processedAt`은 중복을 확인하고 이벤트 처리를 종료한 시각이다.
- 동시 실행: 여러 릴레이의 처리 시도를 허용하고 출고는 하나만 생성되도록 보장한다.
- `FAILED`가 되면 새 자동 재시도를 중단한다. 이미 시작한 시도의 실패는 횟수에 반영하므로 6회를 넘을 수 있고, 이미 시작한 시도가 성공하면 횟수를 증가시키고 `PROCESSED`로 전환한다. `PROCESSED` 저장 후 도착한 중복·실패 결과는 상태, 처리 시각, 시도 횟수를 갱신하지 않는다.

## 현재 구현

- 결제 저장·주문 상태 변경·아웃박스 기록은 같은 트랜잭션에 참여한다. 이벤트는 `SHIPMENT_CREATION_REQUESTED`, payload는 `{"orderId": 123}`이며 이벤트 `id`가 메시지 식별자다.
- V3 마이그레이션으로 `attempt_count INT NOT NULL DEFAULT 0`, `last_failed_at DATETIME(6) NULL`을 추가했다. 엔티티의 `attemptCount`도 0으로 초기화한다.
- `ShipmentScheduler.run()`은 10초마다 `PENDING` 후보를 조회하고 이벤트 ID와 판단 시각을 `ShipmentService.createShipmentFromEvent()`에 전달한다. 서비스는 이벤트마다 쓰기 트랜잭션을 시작해 ID로 다시 조회한다.
- 출고 생성과 `PROCESSED` 전환은 같은 DB 트랜잭션에서 커밋한다. 기존 출고가 있으면 JPA 변경 감지로 `ALREADY_PROCESSED`, 증가한 시도 횟수, 처리 시각을 저장한다. 상태는 `OutboxEventStatus` enum을 사용하고 DB에는 이름을 문자열로 저장한다.
- 테스트에서는 공통 설정으로 자동 스케줄링을 끈다. 운영 설정은 `SchedulingConfig`의 `app.scheduling.enabled`로 제어한다.

## 다음 대기 지점

- 사용자는 결과 저장 전 프로세스가 중단된 시도를 재시도 한도에 의도적으로 포함하지 않는 방향을 설명했다. 해당 정책은 추후 다시 논의하기로 했다. 현재 코드에서는 결과 저장 전 중단된 시도의 횟수가 DB에 반영되지 않는다. 작업 목록에는 이 주제를 후속 과제로 적어 두었으며, 정책을 다시 논의할 때 표현을 맞춘다.
- 5-3의 다음 작업은 동시 출고 생성 방지와 이벤트 갱신의 구현 방식을 결정하는 것이다. 확정 정책과 테스트 기댓값은 작업 목록의 5-3에 정리했다.
- 다음 세션에는 실제 Git 상태와 작업 목록을 대조한 뒤 현황을 보고하고 사용자가 선택한 작업을 기다린다.

## 검증 결과와 한계

- 2026-12-06 `./gradlew test` 전체 25개 통과. `ShipmentSchedulerFailTest` 6개는 `ShipmentService`를 spy로 감싸 이벤트 처리는 실행하고 출고 생성 실패를 재현한다.
- 중복 테스트 2개는 기존 출고와 `PENDING` 이벤트로 재처리 시점의 DB 상태를 재현하고, `ALREADY_PROCESSED` 전환과 이후 처리 제외를 확인한다. 실제 프로세스 중단은 재현하지 않았다.
- 테스트 트랜잭션 없이 서비스의 건별 커밋을 확인한 버전도 전체 테스트가 통과했다. 그 테스트 변경은 되돌렸고, 현재 커밋의 중복 테스트는 `@Transactional` 안에서 실행된다. 복원 후에도 전체 테스트가 통과했다.
- 기존 대표 테스트는 실제 JSON 저장·조회와 수동 릴레이 정상 처리·대상 제외를 검증했다. 기존 취소·출고 테스트는 결제 후 출고를 직접 생성하고, `PaymentApiTest`는 결제 요청 전에 출고를 직접 생성한다.
- 결제 → 아웃박스 → 릴레이 연결, 결제·아웃박스 동시 롤백, 자동 스케줄링, 창고 중지·재개, 지연·동시 실행 검증은 남아 있다.

## 주요 파일

- `docs/stage-3-outbox.md`
- `src/main/java/com/sshyuny/omswms/common/OutboxEvent.java`
- `src/main/java/com/sshyuny/omswms/common/OutboxEventJpaRepository.java`
- `src/main/java/com/sshyuny/omswms/common/SchedulingConfig.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentScheduler.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentService.java`
- `src/main/resources/db/migration/V3__add_outbox_retry_columns.sql`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerDuplicateHandlingTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerFailTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerTest.java`
- `src/test/java/com/sshyuny/omswms/IntegrationTest.java`
