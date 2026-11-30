# 3단계 아웃박스 작업 인수인계

## 목표와 현재 위치

- 이슈: [#6 — 출고 처리가 느려지거나 실패하면 결제 완료까지 영향을 받음](https://github.com/sshyuny/oms-wms-lab/issues/6)
- 결제 시 출고 생성 직접 호출을 아웃박스 처리로 분리한다.
- 작업 목록과 정책·진행 기록: [stage-3-outbox.md](stage-3-outbox.md)
- 1~4단계 구현 후 **5-1. 실패 대응을 일부 구현**했다. 5-2 중복 대응, 5-3 동시 실행 대응은 정책만 정했고 구현은 남아 있다.
- 사용자 작업 순서: ① 테이블 수정 후 전체 테스트 ② 테스트 케이스 작성 ③ 구현. ①은 완료했고, 현재 일부 케이스의 테스트·구현을 진행했다.
- 다음 세션은 5-1 리뷰에서 남긴 항목 중 사용자가 선택하는 작업부터 이어간다. 이후 6단계에서 통합 재현·회귀 검증을 진행한다.

## 역할과 읽기 범위

- 먼저 `AGENTS.md`, `README.md`, `docs/project-overview.md`, 이 문서와 작업 목록을 읽고 실제 Git 상태를 대조한다.
- 사용자는 AI와 개념·세부 설계를 논의하지만 최종 설계는 사용자가 결정한다. AI는 리뷰어이며 코드 작성·수정은 구체적인 지시를 받은 뒤 진행한다.
- 맥락 복원 후 현재 상태를 보고하고 사용자의 다음 작업 선택을 기다린다. 선제 구현하거나 이 문서만으로 추가 수정을 허용받았다고 해석하지 않는다.
- 기존 문서에 기록된 읽기 허용 범위는 `DO-NOT-READ/stage-3.md`의 해답·실제 해결 기록까지다. 이번 대화에서는 재열람하지 않았다. 맥락 복원 목적으로 재열람할 필요는 없으며, 다른 단계 파일과 `base-plan.md`는 읽지 않는다.

## Git 상태 (2026-11-30 확인)

- 브랜치: `bugfix/ship-1/outbox`
- HEAD: `cb1217b` — 실행 시간을 매개변수로 주입한다
- 로컬 추적 정보 기준 원격보다 9커밋 앞서 있다. 원격 갱신 조회는 하지 않았다.
- 문서 갱신 전 미커밋 변경은 `docs/stage-3-outbox.md`뿐이었다. 이번 마무리에서 이 인수인계 문서도 갱신했다. 두 문서 모두 보존하며 커밋·push하지 않았다.
- 최근 커밋: `7e04ed8` 재시도 컬럼 추가, `c06f04c` 실패 기록, `cdfa95c` 10분 간격 판단, `cb1217b` 판단 시각 주입.
- 사용자 작성 코드만 커밋할 때는 공동 작성자 표시를 붙이지 않는다. AI가 작성·수정한 코드나 문서가 포함된 커밋에만 표시한다.
- 이전 시도 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7)은 머지 없이 닫혔다. 이전 브랜치 `bugfix/ship-1/shipment-payment-failure`는 보존하기로 했다.

## 확정 정책

- 실패: payload 역직렬화·주문 ID 변환 오류를 포함한 모든 실패에 동일 정책을 적용하고, 한 이벤트가 실패해도 나머지 처리를 계속한다.
- 최초 포함 최대 6회 시도한다. 처리 시작 직전 `attempt_count`를 증가시키고, 도중 프로세스가 중단된 시도도 횟수에 포함한다.
- 실패 시 `last_failed_at`을 기록한다. 실패 시각부터 10분 후 재시도하며 `next_attempt_at`은 두지 않는다.
- 6번째 실패 시 `FAILED`로 전환하고 자동 재시도를 중단한다. 6번째 시도 중 중단되어 `PENDING`·횟수 6이 남아도 다음 실행에서 추가 시도 없이 `FAILED`로 전환한다.
- 중복: 해당 주문의 출고가 이미 있으면 추가 생성 없이 `ALREADY_PROCESSED`로 종료하고 자동 재시도하지 않는다. 출고 생성 후 완료 표시 전 중단·재실행도 중복 대응에서 검증한다.
- 동시 실행: 여러 릴레이의 처리 시도는 허용하되 출고는 하나만 생성되도록 보장한다. 구체적인 보장 방법과 동시 상태·횟수 갱신 규칙은 미결정이다.

## 현재 구현

- 결제 저장·주문 상태 변경·아웃박스 기록은 같은 트랜잭션에 참여한다. 이벤트는 `SHIPMENT_CREATION_REQUESTED`, payload는 `{"orderId": 123}`이며 이벤트 `id`가 메시지 식별자다.
- V3 마이그레이션으로 `attempt_count INT NOT NULL DEFAULT 0`, `last_failed_at DATETIME(6) NULL`을 추가했다. 엔티티의 `attemptCount`도 0으로 초기화한다.
- `ShipmentScheduler.run()`이 10초 주기로 실행되어 `processPendingEvents(LocalDateTime evaluationTime)`을 호출한다. 처리 메서드는 package-private으로 테스트에서 판단 시각을 전달할 수 있다.
- 마지막 실패 후 10분 미경과 이벤트는 건너뛴다. 출고 생성은 같은 애플리케이션의 `ShipmentService.createShipment()`를 호출한다.
- 성공 시 `PROCESSED`와 완료 시각, 출고 생성 예외 시 실패 시각과 횟수를 저장한다. 완료·실패 시각은 각 발생 시점의 `LocalDateTime.now()`를 사용한다.
- 테스트에서는 공통 설정으로 자동 스케줄링을 끈다. 운영 설정은 `SchedulingConfig`의 `app.scheduling.enabled`로 제어한다.

## 최근 리뷰와 다음 대기 지점

다음 항목은 확인된 미완료 사항이다. 해결 방식은 사용자가 결정하고 구체적인 코드 변경을 지시한다.

- 실패 테스트 두 번째 메서드는 `flush()`·`clear()` 후 기존 객체를 검증한다. DB 재조회 검증으로 보완할 필요가 있다.
- 시도 횟수는 객체에서 먼저 증가하지만 DB 저장은 출고 처리 이후다. 처리 도중 중단된 시도의 횟수 보존은 아직 보장하지 않는다. 저장 방식·트랜잭션 범위 논의가 필요하다.
- payload 역직렬화·주문 ID 변환은 `try` 밖이라 오류가 나면 실패 기록 없이 나머지 이벤트 처리도 중단된다.
- 최대 6회 제한, `FAILED` 전환, 6번째 시도 중단 후 처리는 미구현이다.
- 다른 이벤트 처리 계속 여부와 중단 상황의 테스트는 남아 있다.
- 다음 첫 행동: 실제 상태와 문서를 대조한 뒤 위 남은 항목을 짧게 보고하고, 사용자의 작업 선택을 기다린다. 우선순위나 해법을 새로 확정하지 않는다.

## 검증 결과와 한계

- 2026-11-17 `./gradlew test --rerun-tasks`: 스키마 변경 후 전체 17개 통과, 실패·오류·건너뜀 0개.
- 2026-11-30 최근 `./gradlew test --tests '*ShipmentSchedulerFailTest' --rerun-tasks`: 두 테스트 통과.
- 실패 테스트는 출고 서비스를 mock으로 대체한다. 최초 출고 생성 실패 후 실패 시각·횟수 기록, 정확히 10분 전 실패한 이벤트의 재처리 및 9분 59초 전 실패한 이벤트의 제외를 확인한다. 앞서 적은 DB 재조회 검증 한계가 있다.
- 실패 대응 및 메서드 분리 이후 전체 테스트는 아직 실행하지 않았다. 두 테스트 통과를 5-1 전체 완료로 보지 않는다.
- 기존 대표 테스트는 실제 JSON 저장·조회 및 수동 릴레이 정상 처리·대상 제외를 검증했다. 기존 취소·출고 테스트는 결제 후 출고를 직접 생성하고, `PaymentApiTest`는 결제 요청 전에 출고를 직접 생성한다.
- 결제 → 아웃박스 → 릴레이 연결, 결제·아웃박스 동시 롤백, 자동 스케줄링, 창고 중지·재개, 지연·중복·동시 실행 검증은 남아 있다.

## 주요 파일

- `docs/stage-3-outbox.md`
- `src/main/java/com/sshyuny/omswms/common/OutboxEvent.java`
- `src/main/java/com/sshyuny/omswms/common/OutboxEventJpaRepository.java`
- `src/main/java/com/sshyuny/omswms/common/SchedulingConfig.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentScheduler.java`
- `src/main/java/com/sshyuny/omswms/shipment/ShipmentService.java`
- `src/main/resources/db/migration/V3__add_outbox_retry_columns.sql`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerFailTest.java`
- `src/test/java/com/sshyuny/omswms/shipment/ShipmentSchedulerTest.java`
- `src/test/java/com/sshyuny/omswms/IntegrationTest.java`
