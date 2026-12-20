# 세션 인수인계

## 현재 위치 (2026-12-18)

- 3단계(이슈 [#6](https://github.com/sshyuny/oms-wms-lab/issues/6), 아웃박스)는 [PR #8](https://github.com/sshyuny/oms-wms-lab/pull/8)로 머지 완료. 후속 리팩토링은 [PR #9](https://github.com/sshyuny/oms-wms-lab/pull/9)(`createShipmentFromEvent` 정리)와 [PR #10](https://github.com/sshyuny/oms-wms-lab/pull/10)(Clock 주입)으로 머지 완료.
- 이번 세션: 4-1 `[OUTBOX-1]`([#11](https://github.com/sshyuny/oms-wms-lab/issues/11))을 [PR #13](https://github.com/sshyuny/oms-wms-lab/pull/13)으로 머지 완료(머지 커밋 `d83e698`). 이슈 #11은 닫혔다.
  - `shipment.ShipmentEventProcessor`(`@Component`)로 `createShipmentFromEvent` 흐름 전체와 트랜잭션 경계를 옮겼다. `ShipmentService`에는 `createShipment`, `hasShipmentOf`, 조회, 피킹·패킹·출고만 남는다. 호출 구조는 `ShipmentScheduler` → `ShipmentEventProcessor` → `ShipmentService`다.
  - 트랜잭션 경계(A안): 분리만 하면 `createShipment`의 `@Transactional`이 프록시를 거쳐 처음 적용되어, 업무 예외가 바깥 트랜잭션을 rollback-only로 표시하고 실패 기록이 사라졌다(`PaymentApiTest.창고가_중지돼있어도_결제가_완료된다` 실패). `createShipment`에서 `@Transactional`을 빼고 클래스 수준 `readOnly`를 조회 메서드 3개로 내려 분리 전 동작을 유지했다. B안(`noRollbackFor = BusinessException.class`)은 다른 런타임 예외가 여전히 롤백되어 버렸다.
  - 코드와 테스트 수정은 사용자 지시로 AI가 작성했다(커밋에 공동 작성자 표시).
  - 상세 기록: [refactor-create-shipment-from-event.md](refactor-create-shipment-from-event.md) 10번 "적용"
- 새 이슈 [#12](https://github.com/sshyuny/oms-wms-lab/issues/12) `[OUTBOX-2]`를 등록했다(리포지토리 안 DB 오류 시 시도 횟수·실패 시각 유실). 실패를 별도 트랜잭션에서 기록하는 정책 변경 후보(F)를 다룬다. 4-1은 동작 보존 리팩토링이라 분리했다. 브랜치는 `bugfix/outbox-2/...`로 잡았고, **4-2 뒤에 3단계 후속 작업과 함께 진행**한다.
- 다음 과제: 4-2 `[WH-1]`(두 번째 창고 추가, 분할 출고). 이슈는 아직 없다. 브랜치 `feature/wh-1/...`.
- 블로그 글은 `date`를 현재보다 과거로 둔다(미래 시각이면 Jekyll이 빌드에서 뺀다). 3단계 작업 목록과 정책 기록: [stage-3-outbox.md](../stage-3-outbox.md)

## 역할과 읽기 범위

- 먼저 `AGENTS.md`, `README.md`, `docs/project-overview.md`, 이 문서를 읽고 실제 Git 상태를 대조한다.
- 사용자는 AI와 개념·세부 설계를 논의하지만 최종 설계는 사용자가 결정한다. AI는 리뷰어이며 코드 작성·수정은 구체적인 지시를 받은 뒤 진행한다.
- 맥락 복원 후 현재 상태를 보고하고 사용자의 다음 작업 선택을 기다린다. 이 문서만으로 구현이나 외부 변경을 허용받았다고 해석하지 않는다.
- `DO-NOT-READ/stage-3.md`는 3단계 완료 후 사용자 요청으로 읽었다. 다른 단계 파일(4단계 포함)과 `base-plan.md`는 읽지 않는다. 이번 세션에서는 `DO-NOT-READ`를 읽지 않았다.
- `docs/session/TASKS.md`는 사용자가 읽지 말라고 해 열지 않는다(이번 세션에서 `rg` 검색 결과에 첫 줄이 한 번 나왔지만 열지 않았다).

## Git 상태

- 로컬 `main`은 이 문서 커밋 직전 `origin/main`과 같았다(`d83e698`).
- 작업 브랜치 `refactor/outbox-1/split-event-processing`은 로컬에서 삭제했고 원격 브랜치는 남겼다.
- 이전 시도 브랜치 `bugfix/ship-1/shipment-payment-failure`(닫힌 [PR #7](https://github.com/sshyuny/oms-wms-lab/pull/7))는 로컬·원격 모두 보존한다.
- 사용자 작성 코드만 커밋할 때는 공동 작성자 표시를 생략한다. AI가 작성·수정한 코드나 문서가 포함된 커밋에는 표시한다.
- `main` 직접 커밋·일반 push는 개인 저장소 예외로 허용되지만, amend·reset·rebase는 하지 않는다(문구 수정도 새 커밋으로).

## 다음 PR로 넘긴 작업 (3단계 후속)

**4-2 뒤로 보류**(2026-12-17 결정). #12 외에는 이슈·브랜치를 아직 정하지 않았다.

- [#12](https://github.com/sshyuny/oms-wms-lab/issues/12) `[OUTBOX-2]`: 결과 저장 전 리포지토리 안의 DB 예외로 이벤트 트랜잭션이 롤백되면 시도 횟수·`last_failed_at`이 남지 않는다. 이번 세션에서 논의한 방법:
  - 방법 1(F 후보): 처리기에서 실패를 잡지 않고 롤백한 뒤, 스케줄러 반복문의 `catch`에서 새 트랜잭션으로 이벤트를 다시 잠그고 상태를 확인한 뒤 실패를 기록한다. 시도 횟수 증가도 실패 기록 쪽에서 해야 한다. 기록하면 안 되는 예외(이벤트 없음, 락 실패 등)의 구분과 동시 실행 확인이 필요하다. `한_이벤트의_처리에_실패해도_다른_이벤트를_처리한다`의 기대값(`PENDING` 유지)이 바뀐다.
  - 방법 2: `createShipment`만 `REQUIRES_NEW`. 출고와 이벤트 상태가 따로 커밋되고 커넥션을 두 개 쓰며, 출고 생성 경로만 해결한다.
  - 처리기 안에서 실패 기록만 `REQUIRES_NEW`로 빼는 방법은 바깥 트랜잭션이 이벤트 행 락(`PESSIMISTIC_WRITE`)을 쥐고 있어 락 대기에 걸린다.
  - 방법은 사용자가 아직 정하지 않았다. 8번(`catch` 범위 좁히기) 재검토의 전제 조건이기도 하다.
- 결제 후 릴레이가 출고를 만들기 전 구간에서 결제 완료 주문을 취소하는 경우. `OrderService.cancelOrder()`는 `PAID` 주문의 출고가 없으면 `SHIPMENT_NOT_FOUND`를 던진다.
- PG 승인과 DB 기록 불일치. `fakePgClient.approve()`가 DB 기록보다 먼저 호출되어 이후 DB 작업이 실패하면 PG 승인만 남는다. 정책(PG 취소 요청 등)부터 정해야 한다.
- 결제·아웃박스 동시 롤백 검증 테스트. 같은 트랜잭션 구조로 보장되지만 테스트는 없다.
- 해답 파일의 남은 체크포인트(참고): 출고 완료 → 주문 상태 갱신 분리, 모듈 경계 정리.

## 검증 결과와 한계

- 2026-12-18 `./gradlew test --rerun-tasks` 전체 55개 통과(PR #13 코드 기준). 이 저장소에는 PR CI가 없다.
- 머지 커밋 `d83e698`의 트리가 작업 브랜치와 같음을 확인했다. 머지 후 `main`에서 테스트를 다시 돌리지는 않았다.
- `ShipmentSchedulerFailTest`는 테스트 메서드에 `@Transactional`이 붙어 있어 처리기 트랜잭션이 테스트 트랜잭션에 참여한다. 그래서 커밋 시점의 rollback-only 회귀를 잡지 못한다(A안 적용 전에도 통과, 2026-12-18 실험으로 확인). 스텁 예외 자체는 프록시를 거쳐 rollback-only를 표시한다. 커밋까지 검증하는 테스트는 `PaymentApiTest` 하나뿐이다.
- `IntegrationTest.createShipment` 헬퍼는 트랜잭션 없이 `createShipment`를 부르므로 창고 조회와 출고 저장이 각각 리포지토리 트랜잭션에서 실행된다. 운영 코드의 호출 경로는 처리기뿐이다.
- 자동 스케줄링 실제 동작, 실제 프로세스 중단, 출고 지연 측정은 검증하지 않았다.
- 테스트 SQL 로그는 `SPRING_JPA_SHOW_SQL=true` 환경변수로 켠다. IDE 테스트 러너는 Lombok 문제로 쓰지 않고 Gradle로 실행한다(IDE 진단 오류도 무시).

## 다음 대기 지점

- 다음 세션 첫 행동: 4-2 `[WH-1]`을 시작할지 사용자에게 확인한다. 시작하면 AI가 `docs/project-overview.md`의 4단계 요구를 바탕으로 이슈 초안(현상·기대 동작·완료 기준, 원인·코드 위치 없음)을 쓰고, 사용자 승인 후 `gh`로 올린다. `DO-NOT-READ/stage-4.md`는 열지 않는다.
