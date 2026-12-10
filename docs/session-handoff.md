# 3단계 아웃박스 작업 인수인계

## 목표와 현재 위치

- 이슈: [#6 — 출고 처리가 느려지거나 실패하면 결제 완료까지 영향을 받음](https://github.com/sshyuny/oms-wms-lab/issues/6)
- 결제 시 출고 생성 직접 호출을 아웃박스 처리로 분리한다.
- 작업 목록과 정책·진행 기록: [stage-3-outbox.md](stage-3-outbox.md)
- 1~4단계, 5-1 실패 대응(2026-12-10 보완 포함), 5-2 순차 중복 대응을 완료했다. 5-3 동시 실행은 이벤트 행 잠금(A)으로 해결했고 나머지 검증 케이스가 남아 있다.

## 역할과 읽기 범위

- 먼저 `AGENTS.md`, `README.md`, `docs/project-overview.md`, 이 문서와 작업 목록을 읽고 실제 Git 상태를 대조한다.
- 사용자는 AI와 개념·세부 설계를 논의하지만 최종 설계는 사용자가 결정한다. AI는 리뷰어이며 코드 작성·수정은 구체적인 지시를 받은 뒤 진행한다.
- 맥락 복원 후 현재 상태를 보고하고 사용자의 다음 작업 선택을 기다린다. 선제 구현하거나 이 문서만으로 추가 수정을 허용받았다고 해석하지 않는다.
- 기존 문서에 기록된 읽기 허용 범위는 `DO-NOT-READ/stage-3.md`의 해답·실제 해결 기록까지다. 맥락 복원 목적으로 재열람할 필요는 없으며, 다른 단계 파일과 `base-plan.md`는 읽지 않는다.

## Git 상태 (2026-12-10 확인)

- 브랜치 `bugfix/ship-1/outbox`. 이번 세션 커밋은 모두 push하지 않았다.
- `7cf322c` 스케줄러 반복문 이벤트 단위 예외 격리와 실패 테스트(사용자 커밋), `3bbd80b` 원인 분석·결정 문서, `6321518` 이벤트 행 잠금 조회(A, 사용자 커밋), `c66251a` 불필요한 `save()` 제거.
- 세션 종료 시 `docs/stage-3-outbox.md`, 이 문서의 수정이 커밋되지 않은 상태로 남아 있다(사용자 요청 시 커밋).
- 사용자 작성 코드만 커밋할 때는 공동 작성자 표시를 생략한다. AI가 작성·수정한 코드나 문서가 포함된 커밋에는 표시한다.
- 이전 시도 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7)은 머지 없이 닫혔다. 이전 브랜치 `bugfix/ship-1/shipment-payment-failure`는 보존하기로 했다.

## 확정 정책

- 실패: payload 역직렬화·주문 ID 변환 오류를 포함한 모든 실패에 동일 정책을 적용하고, 한 이벤트가 실패해도 나머지 처리를 계속한다.
- 재시도는 5회까지 허용한다(최초 시도 포함 6회). 현재 구현은 처리 시작 직전 메모리에서 `attempt_count`를 증가시키고 결과와 함께 DB에 저장한다.
- 실패 시 `last_failed_at`을 기록하고 10분 후 재시도한다. 6번째 실패는 `FAILED`로 전환한다. 재시도 대기 조건을 통과한 `PENDING` 이벤트의 저장된 횟수가 6회 이상이면 추가 호출 없이 `FAILED`로 전환한다.
- 중복: `PENDING` 이벤트의 주문에 이미 출고가 있으면 `ALREADY_PROCESSED`로 종료하고 자동 재시도하지 않는다. `processedAt`은 중복을 확인하고 이벤트 처리를 종료한 시각이다.
- 동시 실행: 여러 릴레이의 처리 시도를 허용하고 출고는 하나만 생성되도록 보장한다. 구현은 이벤트 재조회를 `PESSIMISTIC_WRITE` 잠금 조회(`findByIdWithLock`)로 바꾼 A다. `REQUIRES_NEW` 분리(E)는 출고·이벤트 완료의 원자성과 커넥션 풀 문제로 적용하지 않았다. 유니크 제약은 안전장치로 유지한다.
- 경합 로그 수준 정책은 A 적용 후 경합이 예외 없이 상태 검사에서 빠지므로 적용할 상황이 없어졌다. 5-2의 중복 확인 분기는 현재 방어 코드 역할이며 정책은 유지한다.
- `FAILED`가 되면 새 자동 재시도를 중단한다. 이미 시작한 시도의 실패는 횟수에 반영하므로 6회를 넘을 수 있고, 이미 시작한 시도가 성공하면 횟수를 증가시키고 `PROCESSED`로 전환한다. `PROCESSED` 저장 후 도착한 중복·실패 결과는 상태, 처리 시각, 시도 횟수를 갱신하지 않는다.

## 현재 구현

- 결제 저장·주문 상태 변경·아웃박스 기록은 같은 트랜잭션에 참여한다. 이벤트는 `SHIPMENT_CREATION_REQUESTED`, payload는 `{"orderId": 123}`이며 이벤트 `id`가 메시지 식별자다.
- V3 마이그레이션으로 `attempt_count`, `last_failed_at`을 추가했다.
- `ShipmentScheduler.processPendingEvents()`는 `PENDING` 후보를 조회하고 이벤트마다 `ShipmentService.createShipmentFromEvent()`를 호출한다. 이벤트 단위로 `Exception`을 잡아 `log.error`(예외 포함)를 남기고 다음 이벤트로 넘어간다.
- 서비스는 이벤트마다 쓰기 트랜잭션을 시작해 잠금 조회로 이벤트를 다시 읽는다. 출고 생성과 `PROCESSED` 전환은 같은 트랜잭션에서 커밋한다. `createShipment()`는 자기 호출이라 별도 `@Transactional`이 적용되지 않는다.
- 테스트에서는 공통 설정으로 자동 스케줄링을 끈다. 운영 설정은 `SchedulingConfig`의 `app.scheduling.enabled`로 제어한다.

## 다음 대기 지점

- 다음 세션 첫 작업(사용자 지정): 5-3 나머지 검증 케이스. A 적용 후 각 케이스가 재현 가능한지부터 따져 본다.
- 이후: 6단계 검증, PR 초안, README 단계별 기록 행.
- 후속 과제(이번 범위 밖): 결과 저장 전 프로세스 중단과 리포지토리 안 DB 예외로 롤백될 때 시도 횟수·`last_failed_at`이 남지 않는 문제. 후보는 반복문에서 잡은 뒤 새 트랜잭션에서 실패를 기록하는 방법(F).
- 다음 세션에는 실제 Git 상태와 작업 목록을 대조한 뒤 현황을 보고하고 사용자가 선택한 작업을 기다린다.

## 검증 결과와 한계

- 2026-12-10 `./gradlew test` 전체 27개 통과(반복문 격리와 `e` 로그 추가 후).
- `ShipmentSchedulerConcurrencyTest`: `PENDING` 이벤트 하나를 10개 스레드가 동시에 처리. A 적용 전 3회 모두 `UnexpectedRollbackException`으로 실패, 적용 후 5회 모두 통과(잠금 조회 10회, insert 1회, `Duplicate entry` 0건).
- `ShipmentSchedulerFailTest.한_이벤트의_실패가_다른_이벤트에_영향을_미치지_않는다`: 기존 출고 + `hasShipmentOf` 스텁으로 실제 유니크 위반을 일으킨다. 격리 전 `UnexpectedRollbackException`으로 실패, 격리 후 통과.
- 실제 프로세스 중단, 결제 → 아웃박스 → 릴레이 연결, 결제·아웃박스 동시 롤백, 자동 스케줄링, 창고 중지·재개, 지연 검증은 남아 있다.
- 테스트 실행 시 `-Dspring.jpa.show-sql`은 테스트 JVM에 전달되지 않는다. SQL 로그는 `SPRING_JPA_SHOW_SQL=true` 환경변수로 켠다. IDE 테스트 러너는 Lombok 문제로 쓰지 않고 Gradle로 실행한다.

## 주요 파일

- `docs/stage-3-outbox.md`
- `src/main/java/com/sshyuny/omswms/common/OutboxEvent.java`
- `src/main/java/com/sshyuny/omswms/common/OutboxEventJpaRepository.java`
- `src/main/java/com/sshyuny/omswms/common/SchedulingConfig.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentScheduler.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentService.java`
- `src/main/resources/db/migration/V3__add_outbox_retry_columns.sql`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerConcurrencyTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerDuplicateHandlingTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerFailTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerTest.java`
- `src/test/java/com/sshyuny/omswms/IntegrationTest.java`
