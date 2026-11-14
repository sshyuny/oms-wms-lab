# 3단계 아웃박스 작업 인수인계

## 목표와 현재 위치

- 이슈: [#6 — 출고 처리가 느려지거나 실패하면 결제 완료까지 영향을 받음](https://github.com/sshyuny/oms-wms-lab/issues/6)
- 결제 시 출고 생성 직접 호출을 아웃박스 처리로 분리한다.
- 작업 목록과 결정 기록: [stage-3-outbox.md](stage-3-outbox.md)
- 1단계 설계, 2단계 기본 스키마, 3단계 결제 아웃박스 기록, 4단계 릴레이 프로덕션 코드까지 구현했다.
- 5단계 전에 설정 분리·대표 테스트 추가·기존 테스트 보완을 마쳤고, 전체 테스트 17개가 통과했다.
- 다음은 **5단계 실패·중복·동시 실행 대응** 논의다. 이후 6단계에서 남은 재현 테스트와 회귀 검증을 진행한다.

## 역할과 읽기 범위

- 먼저 `AGENTS.md`, `README.md`, `docs/project-overview.md`, 이 문서와 작업 목록을 읽고 실제 Git 상태를 대조한다.
- 사용자는 아웃박스 첫 적용이라 AI와 개념·세부 설계를 함께 논의하고 필요하면 코드 예시를 요청한다. 최종 설계는 사용자가 결정하며, 프로젝트 코드 작성·수정은 구체적인 지시를 받은 뒤 진행한다.
- 다음 세션에서는 맥락을 파악한 뒤 사용자의 5단계 논의를 기다린다. 선제 구현하지 않는다.
- 기존 허용 범위는 `DO-NOT-READ/stage-3.md`의 해답·실제 해결 기록까지다. 이전 세션에서 읽었다는 기록이며, 이번 세션에는 재열람하지 않았다. 다른 단계 파일과 `base-plan.md`는 읽지 않는다. 새 세션에서 맥락 복원만을 위해 재열람할 필요는 없다.

## Git 상태

- 브랜치: `bugfix/ship-1/outbox`
- 문서 갱신 직전 HEAD: `78d421b` — 출고 비동기 처리 흐름에 맞게 기존 테스트를 수정한다
- 로컬 추적 정보 기준 원격보다 3커밋 앞서 있다. 갱신 전 미커밋 변경은 `docs/stage-3-outbox.md`였으며, 이번에는 작업 목록과 이 인수인계 문서를 갱신했다. 커밋·push는 하지 않았다.
- 이전 시도 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7)은 머지 없이 닫혔다. 이전 브랜치 `bugfix/ship-1/shipment-payment-failure`는 보존하기로 했다.
- 사용자 작성 코드만 커밋할 때는 공동 작성자 표시를 붙이지 않는다. AI가 작성·수정한 코드나 문서가 포함된 커밋에만 표시한다.

## 합의와 구현

- 공용 `outbox_event` 테이블: `id`, `event_type`, JSON `payload`, `status`, `created_at`, `processed_at`, `(status, id)` 인덱스.
- `id`가 메시지 고유 ID다. 이벤트는 `SHIPMENT_CREATION_REQUESTED`, payload는 `{"orderId": 123}`이다.
- `OutboxEvent`는 생성자에서 `PENDING`과 생성 시각을 설정하며, Hibernate JSON 매핑을 사용한다.
- `V2__create_outbox_event.sql`로 테이블을 생성한다.
- `PaymentService.approve()`가 `ShipmentEventRepository.publishShipmentCreation()`을 호출한다. 결제 저장·주문 상태 변경·아웃박스 기록은 같은 트랜잭션에 참여한다.
- `ShipmentScheduler`는 `@Scheduled(fixedRate = 10000)`으로 미처리 출고 이벤트를 조회한다. `SchedulingConfig`에서 `@EnableScheduling`을 활성화한다. `app.scheduling.enabled`가 미지정이거나 `true`이면 켜지고, `false`이면 꺼진다.
- 전달은 같은 애플리케이션의 `ShipmentService.createShipment()` 메서드 호출이다. HTTP·메시지 브로커는 사용하지 않는다.
- 성공 후 `PROCESSED`와 현재 처리 완료 시각을 저장한다. 출고 생성 예외는 로그로 남기며 DB의 이벤트는 `PENDING`으로 남는다.
- 실패 로그에는 이벤트 ID, 주문 ID, 예외 스택 트레이스가 포함된다.

## 5단계에 남긴 사항

아래는 리뷰에서 남긴 검토 항목이며, 구체적인 대응 설계는 아직 정하지 않았다.

- 출고 생성 성공 후 이벤트 완료 저장 전에 중단되거나 저장이 실패하는 경우
- 동일 이벤트 재처리와 여러 릴레이의 동시 처리
- 특정 이벤트의 반복 실패와 재시도 정책, 필요한 추가 컬럼
- payload 역직렬화와 주문 ID 변환이 `try` 밖에 있어, 예외가 나면 해당 실행의 나머지 이벤트 처리가 중단되는 문제

## 검증 결과와 한계

- 최근 커밋: `a06bd41` 설정 분리·프로퍼티 제어, `d962fc5` 대표 테스트 추가·실행 격리, `78d421b` 기존 테스트 보완.
- `ShipmentSchedulerTest`는 `IntegrationTest`를 상속한다. 공통 설정으로 자동 스케줄링을 끄고, 매 테스트 전 `outbox_event`를 포함한 테이블 초기화와 창고 `ACTIVE` 복원을 수행한다.
- 대표 테스트는 이벤트를 저장한 뒤 릴레이를 수동 호출하고, `flush()`·`clear()` 후 DB를 재조회한다. 처리 대상의 완료 상태·처리 시각·READY 출고 생성, 이미 처리된 이벤트와 다른 유형 이벤트의 제외를 검증한다. 기존 처리 시각은 고정 시각을 사용한다.
- 최초 전체 실행에서 기존 테스트 3개가 실패했다. 사용자가 출고 서비스 직접 호출 헬퍼를 추가해 보완했다. 취소·출고 테스트는 결제 후, `PaymentApiTest`는 결제 요청 전에 출고를 직접 생성한다.
- 2026-11-14 `./gradlew test --rerun-tasks`: 17개 통과, 실패·오류·건너뜀 0개.
- 대표 테스트의 실제 JSON 저장·조회와 수동 릴레이 정상 처리는 검증했다. 결제 → 아웃박스 → 릴레이 연결, 결제·아웃박스 동시 롤백, 자동 스케줄링, 창고 중지·재개, 지연·중복·동시 실행은 아직 미검증이다.
- 5단계 이후 전체 테스트를 다시 실행한다.

## 주요 파일

- `src/main/java/com/sshyuny/omswms/common/OutboxEvent.java`
- `src/main/java/com/sshyuny/omswms/common/OutboxEventJpaRepository.java`
- `src/main/java/com/sshyuny/omswms/common/JpaConfig.java`
- `src/main/java/com/sshyuny/omswms/common/SchedulingConfig.java`
- `src/main/java/com/sshyuny/omswms/payment/PaymentService.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentEventRepository.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentScheduler.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentService.java`
- `src/main/resources/db/migration/V2__create_outbox_event.sql`

- `src/test/java/com/sshyuny/omswms/IntegrationTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerTest.java`
