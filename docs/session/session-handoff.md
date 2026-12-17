# 세션 인수인계

## 현재 위치 (2026-12-17)

- 3단계(이슈 [#6](https://github.com/sshyuny/oms-wms-lab/issues/6), 아웃박스)는 [PR #8](https://github.com/sshyuny/oms-wms-lab/pull/8)로 머지 완료(`6d178f2`).
- 3단계 후속 리팩토링 `createShipmentFromEvent` 정리는 [PR #9](https://github.com/sshyuny/oms-wms-lab/pull/9)로 머지 완료(`2b62e2c`).
- 이번 세션: 남은 리팩토링 7·8·10번을 정리해 [PR #10](https://github.com/sshyuny/oms-wms-lab/pull/10)으로 머지 완료(머지 커밋 `9a2a0bb`). 연결 이슈는 없다.
  - 7번: `common.ClockConfig`에 `Clock` 빈을 등록하고 `ShipmentService`(완료·실패 시각 4곳)와 `ShipmentScheduler.run`(`evaluationTime`)이 `LocalDateTime.now(clock)`을 쓴다. 테스트는 시각을 검증하는 3개 클래스(`ShipmentSchedulerTest`, `ShipmentSchedulerFailTest`, `ShipmentSchedulerDuplicateHandlingTest`)에만 `@MockitoBean Clock`을 두고 `ShipmentSchedulerTestSupport.fixClock`으로 고정한다.
  - 8번(`catch (Exception)` 범위 좁히기): 시도해 본 뒤 되돌리고 **하지 않기로 결정**. 롤백되면 시도 횟수가 남지 않아 재시도 한도·간격이 적용되지 않고 매 실행(10초)마다 무한 재시도된다. "모든 실패에 같은 재시도 정책"과 어긋난다. F 후보(새 트랜잭션에서 실패 기록) 이후에 다시 볼 수 있다.
  - 10번(이벤트 처리기 분리): **4단계 시작 직전에 별도 리팩토링 PR로 먼저 머지**하기로 결정.
- 다음 진행 순서 (2026-12-17 결정): 4단계를 두 이슈로 나눈다. 3단계 후속 작업은 그 뒤로 미룬다.
  - 4-1 `[OUTBOX-1]` ([#11](https://github.com/sshyuny/oms-wms-lab/issues/11)): 10번 리팩토링(이벤트 처리기 분리). 브랜치 `refactor/outbox-1/...`. 먼저 머지한다. 리팩토링이지만 README "과제별 기록" 표에 한 줄 추가한다.
  - 4-2 `[WH-1]`: 4단계 본 과제(두 번째 창고 추가, 분할 출고). 브랜치 `feature/wh-1/...`.
  - 결정 기록과 남은 항목·위험(3·9번 보류, enum 매핑, Clock 미적용 범위): [refactor-create-shipment-from-event.md](refactor-create-shipment-from-event.md)
- 블로그에 Clock 주입 개인 복기 노트를 발행했다(`sshyuny.github.io` 리포 `_posts/2026-12-17-clock-injection.md`, https://sshyuny.github.io/posts/clock-injection/). 발행 시각을 미래로 두면 Jekyll이 빌드에서 빼므로 `date`는 현재보다 과거로 둔다.
- 3단계 작업 목록과 정책·진행 기록: [stage-3-outbox.md](../stage-3-outbox.md)

## 역할과 읽기 범위

- 먼저 `AGENTS.md`, `README.md`, `docs/project-overview.md`, 이 문서를 읽고 실제 Git 상태를 대조한다.
- 사용자는 AI와 개념·세부 설계를 논의하지만 최종 설계는 사용자가 결정한다. AI는 리뷰어이며 코드 작성·수정은 구체적인 지시를 받은 뒤 진행한다.
- 맥락 복원 후 현재 상태를 보고하고 사용자의 다음 작업 선택을 기다린다. 이 문서만으로 구현이나 외부 변경을 허용받았다고 해석하지 않는다.
- `DO-NOT-READ/stage-3.md`는 3단계 완료 후 사용자 요청으로 읽었다. 다른 단계 파일과 `base-plan.md`는 읽지 않는다. 이번 세션에서는 `DO-NOT-READ`를 읽지 않았다.
- `docs/session/TASKS.md`는 사용자가 읽지 말라고 해 읽지 않았다. 사용자 허락 없이 읽지 않는다.

## Git 상태

- 로컬 `main`은 `origin/main`과 같다(`3d53469`). 미커밋 변경은 이 문서와 리팩토링 기록의 4-1·4-2 진행 방식 추가뿐이다.
- 작업 브랜치 `refactor/ship-1/clock`은 로컬에서 삭제했고 원격 브랜치는 남겼다.
- 이전 시도 브랜치 `bugfix/ship-1/shipment-payment-failure`(닫힌 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7))는 로컬·원격 모두 보존한다.
- 사용자 작성 코드만 커밋할 때는 공동 작성자 표시를 생략한다. AI가 작성·수정한 코드나 문서가 포함된 커밋에는 표시한다.
- `main` 직접 커밋·일반 push는 개인 저장소 예외로 허용되지만, amend·reset·rebase는 하지 않는다(문구 수정도 새 커밋으로).

## 다음 PR로 넘긴 작업 (3단계 후속)

사용자가 다음 PR에서 다루기로 결정했다. **4단계(4-1·4-2) 뒤로 보류**(2026-12-17). 브랜치·이슈는 아직 정하지 않았다.

- 결제 후 릴레이가 출고를 만들기 전 구간에서 결제 완료 주문을 취소하는 경우. `OrderService.cancelOrder()`는 `PAID` 주문의 출고가 없으면 `SHIPMENT_NOT_FOUND`를 던진다.
- PG 승인과 DB 기록 불일치. `fakePgClient.approve()`가 DB 기록보다 먼저 호출되어 이후 DB 작업이 실패하면 PG 승인만 남는다. 정책(PG 취소 요청 등)부터 정해야 한다.
- 결제·아웃박스 동시 롤백 검증 테스트. 같은 트랜잭션 구조로 보장되지만 테스트는 없다.
- 결과 저장 전 프로세스 중단이나 리포지토리 안의 DB 예외로 이벤트 트랜잭션이 롤백될 때 시도 횟수·`last_failed_at`이 남지 않는 문제. 후보는 반복문에서 잡은 뒤 새 트랜잭션에서 실패를 기록하는 방법(F)이다. 8번 재검토의 전제 조건이기도 하다.
- 해답 파일의 남은 체크포인트(참고): 출고 완료 → 주문 상태 갱신 분리, 모듈 경계 정리.

## 검증 결과와 한계

- 2026-12-17 `./gradlew test --rerun-tasks` 전체 55개 통과(PR #10 코드 기준). 이 저장소에는 PR CI가 없다.
- 머지 커밋 `9a2a0bb`의 트리가 작업 브랜치와 같음을 확인했다. 머지 후 `main`에서 테스트를 다시 돌리지는 않았다.
- 자동 스케줄링 실제 동작, 실제 프로세스 중단, 출고 지연 측정은 검증하지 않았다.
- 테스트 SQL 로그는 `SPRING_JPA_SHOW_SQL=true` 환경변수로 켠다. IDE 테스트 러너는 Lombok 문제로 쓰지 않고 Gradle로 실행한다(IDE 진단 오류도 무시).

## 다음 대기 지점

- 다음 세션 첫 행동: 4-1 이슈 [#11](https://github.com/sshyuny/oms-wms-lab/issues/11)은 등록했다. 새 클래스 이름·위치, 옮길 메서드, 작성 주체(사용자 직접 / AI 작성 지시)를 사용자가 정할 때까지 기다린다.
