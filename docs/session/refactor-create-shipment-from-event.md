# `ShipmentService.createShipmentFromEvent` 리팩토링 후보

대상: `src/main/java/com/sshyuny/omswms/shipment/ShipmentService.java` 42–94행
브랜치: `refactor/ship-1/create-shipment-from-event`

아래 항목은 후보 목록이다. 적용 여부와 순서는 사용자가 정한다. 항목마다 **동작 보존 여부**를 표시했다. "동작 변경"으로 표시한 항목은 리팩토링이 아니라 정책 결정이 먼저 필요하다.

## 0. 리팩토링 전에 지켜야 할 제약

리팩토링 중 깨뜨리기 쉬운 전제다. 항목을 고를 때 먼저 확인한다.

1. **검사 순서**: `PENDING` 상태 검사는 시도 횟수 검사(`>= MAX_ATTEMPTS` → `FAILED`)보다 앞에 있어야 한다. `49fc4cc`에서 `PROCESSED` 덮어쓰기 문제를 이 순서로 고쳤다. 재시도 대기 검사와 상태 검사는 둘 다 아무것도 바꾸지 않고 종료하므로 서로 순서를 바꿔도 동작이 같다.
2. **`ShipmentSchedulerFailTest`의 스파이 스텁**: 이 테스트는 `@MockitoSpyBean ShipmentService`로 `createShipment(any())`와 `hasShipmentOf(orderId)`를 스텁한다. 두 호출이 `ShipmentService`의 오버라이드 가능한 메서드를 `this`로 호출하는 구조여야 스텁이 먹힌다. 메서드를 `private`으로 바꾸거나 다른 클래스로 옮기면 테스트를 함께 고쳐야 한다.
3. **테스트 픽스처가 엔티티 setter를 쓴다**: `ShipmentEventFixture.createRetryEvent`와 여러 테스트가 `setAttemptCount`, `setLastFailedAt`, `setCreatedAt`, `setStatus`, `setProcessedAt`을 호출한다. `OutboxEvent`의 setter를 없애면 픽스처 준비 방법도 바꿔야 한다.
4. **완료·실패 시각은 `LocalDateTime.now()`**: `cb1217b`에서 재시도 판단은 `evaluationTime`, 완료·실패 시각은 발생 시점의 `now()`로 정했다(`docs/stage-3-outbox.md` 4단계 기록).
5. **알려진 결함은 이 리팩토링 범위 밖**: 리포지토리 안의 DB 예외(예: 출고 유니크 위반)는 트랜잭션을 rollback-only로 만들어 메서드 안의 `catch`로 잡아도 시도 횟수·`last_failed_at`이 남지 않는다. 인수인계 문서의 후속 작업(F 후보)이며, 리팩토링에서는 현재 동작을 그대로 둔다. `한_이벤트의_처리에_실패해도_다른_이벤트를_처리한다` 테스트가 이 동작(이벤트 `PENDING` 유지)을 고정한다.

## 1. 실패 기록 로직 중복 제거 — 동작 보존

payload 변환 실패 `catch`(64–71행)와 출고 생성 실패 `catch`(83–90행)가 같은 일을 한다.

- 시도 횟수가 한도에 도달했으면 `FAILED`
- `lastFailedAt = now()`
- 에러 로그

차이는 로그 메시지와 `orderId` 포함 여부뿐이다. "실패를 기록한다"는 한 메서드로 묶으면 실패 정책(5-1)이 한 곳에 모인다. 로그는 호출부에 남기거나 메시지를 인자로 받는다.

## 2. 시도 한도 판단 중복 제거 — 동작 보존

`event.getAttemptCount() >= MAX_ATTEMPTS`가 세 번 나온다(51, 65, 84행). 51행은 "시도 전 저장된 횟수가 이미 한도", 65·84행은 "이번 시도가 마지막"이라는 뜻인데 식이 같아서 의미가 코드에 드러나지 않는다. 판단을 이름 있는 메서드(예: 한도 도달 여부)로 추출한다.

## 3. 처리 대상 판단(가드절) 추출 — 동작 보존

47–54행은 "이번 실행에서 시도할 이벤트인가"를 판단한다.

- 마지막 실패 후 10분 미경과 → 건너뜀
- `PENDING` 아님 → 건너뜀
- 저장된 횟수가 한도 → `FAILED` 후 종료

앞의 두 개는 상태를 안 바꾸는 순수 판단이고, 세 번째는 상태를 바꾼다. 순수 판단 두 개를 한 메서드로 추출하고 세 번째는 별도로 두면 "판단"과 "상태 변경"이 섞이지 않는다. 0-1의 순서 제약을 지킨다.

같이 정리할 것: 재시도 간격 `10`(분)이 매직 넘버다. `MAX_ATTEMPTS`처럼 상수(`Duration` 등)로 올린다.

## 4. payload 해석 추출 — 동작 보존

59–71행의 `readValue` → `Long.valueOf` 변환을 "payload에서 주문 ID를 꺼낸다"는 메서드로 추출하면 본문 흐름이 짧아진다. 추출한 메서드가 예외를 던지고 호출부가 1번의 실패 기록을 부르는 형태가 가장 단순하다.

## 5. `ShipmentCreation` record 위치와 타입 — 일부 동작 변경 가능

- **위치**: `ShipmentCreation`은 `ShipmentScheduler`의 내부 record인데 실제로 쓰는 곳은 `ShipmentService`뿐이다. 서비스가 스케줄러를 import하는 역방향 의존이 생긴다. 서비스 쪽 또는 독립 파일로 옮긴다. → 동작 보존.
- **타입**: 발행 측(`ShipmentEventRepository`)은 `Map.of("orderId", Long)`로 숫자 JSON(`{"orderId": 1}`)을 만드는데, 소비 측 record는 `String orderId`로 받은 뒤 `Long.valueOf`로 다시 바꾼다. `Long orderId`로 받으면 변환 단계 하나가 사라진다. → **동작 변경 가능**. `{"orderId": "invalid"}`, `{"orderId": "12"}`, `[]` 같은 입력에서 실패/성공 여부가 같은지 테스트로 확인한 뒤 적용한다(`"invalid"`와 `[]`는 `페이로드_변환에_실패하면_...` 테스트가 덮고, `"12"`는 테스트가 없다).
- **ObjectMapper 비대칭**(참고, 대상 메서드 밖): 발행 측은 `new ObjectMapper()`, 소비 측은 주입받은 `mapper`를 쓴다. 발행·소비가 같은 record를 직렬화/역직렬화하도록 맞추면 payload 형식이 한 곳에서 정의된다.

## 6. 이벤트 상태 변경을 엔티티 메서드로 이동 — 동작 보존, 범위 큼

지금은 서비스가 `setStatus`, `setProcessedAt`, `setAttemptCount`, `setLastFailedAt`을 직접 조합한다. 상태 전이를 `OutboxEvent`의 의도 있는 메서드(시도 시작, 처리 완료, 중복 처리 완료, 실패 기록 등)로 옮기면 서비스는 흐름만 남는다.

- 1·2·3번의 추출 위치를 서비스로 할지 엔티티로 할지가 이 항목에 달려 있다. 먼저 정한다.
- 시각은 인자로 받게 하면(`now`를 호출부에서 넘김) 엔티티가 시계에 의존하지 않는다.
- 0-3 제약: setter를 지울지, 남길지(테스트 준비용) 결정해야 한다. 이번 범위에서는 setter를 남기고 메서드만 추가하는 것이 최소 변경이다.
- `OutboxEvent`는 `common` 패키지의 공용 엔티티다. 출고 이벤트 전용 정책(최대 6회, 10분)은 엔티티가 아니라 서비스에 두는 것이 맞는지 같이 판단한다.

**결정 (2026-12-15): C — 상태 전이와 정책 판단을 모두 엔티티 메서드로 둔다.**

- 비교한 선택지: A(서비스에 유지), B(상태 전이만 엔티티로), C(정책 판단까지 엔티티로).
- 정책 값(최대 6회, 10분)은 서비스가 가지고 인자로 넘긴다. 판단식은 엔티티에 둔다.
- setter는 테스트 준비용으로 남긴다.
- `OutboxEvent`에 추가한 메서드(서비스 적용 전):
  - 판단: `isWaitingRetry(evaluationTime, retryInterval)`, `isPending()`, `hasReachedLimit(maxAttempts)`
  - 전이: `increaseAttempt()`, `markProcessed(processedAt)`, `markAlreadyProcessed(processedAt)`, `markFailed()`, `recordFailure(failedAt, maxAttempts)`(1번 적용 후 시그니처)
  - 단위 테스트: `src/test/java/com/sshyuny/omswms/common/OutboxEventTest.java`. 재시도 대기 경계(정확히 간격 경과 → 대기 아님, 1초 전 → 대기)를 서비스의 기존 판단식과 같게 고정했다.
- 서비스 적용 (2026-12-16): `createShipmentFromEvent`의 getter/setter 조합을 위 메서드 호출로 바꿨다. 재시도 간격은 `RETRY_INTERVAL = Duration.ofMinutes(10)` 상수로 올렸다(3번의 상수화 부분). 검사 순서, `now()` 호출 위치, 두 `catch` 구조는 그대로다. `./gradlew test --rerun-tasks` 전체 45개 통과.
- 1번 적용 (2026-12-16): 두 `catch`의 "한도 도달 시 `FAILED` + 실패 시각 기록"을 엔티티 `recordFailure(failedAt, maxAttempts)` 하나로 합쳤다(A 서비스 private 메서드 대신 B 엔티티 메서드 선택, C 결정과 일관). 로그는 호출부에 남겼다. `./gradlew test --rerun-tasks` 전체 46개 통과.
- 정책 상수 이동 (2026-12-16): `MAX_ATTEMPTS`(6)와 `RETRY_INTERVAL`(10분)을 서비스에서 `OutboxEvent`의 package-private 상수로 옮겼다. 메서드는 `isWaitingRetry(evaluationTime)`, `hasReachedLimit()`, `recordFailure(failedAt)`로 인자가 줄었고 서비스는 정책 값을 보지 않는다. 공용 엔티티라 모든 이벤트 타입이 같은 정책을 따르게 되는 점은 감수했다. 두 번째 이벤트 타입이 생기면 타입별 정책(이벤트 타입 enum 등)으로 옮기는 것을 검토한다. 스케줄러 테스트는 6회·10분을 숫자로 고정하고 있어 값이 바뀌면 그쪽에서 걸린다. `./gradlew test --rerun-tasks` 전체 46개 통과.
- 3번(가드절 추출)은 C 적용으로 조건이 메서드 이름으로 읽히게 되어 효과가 작다. 진행 여부 미정.
- 4·5번 적용 (2026-12-16): payload 해석을 서비스 private 메서드 `parseOrderId(payload)`로 추출했다(형식이 출고 이벤트 전용이라 엔티티가 아닌 서비스에 둠). `ShipmentCreation` record는 스케줄러 내부에서 `shipment` 패키지의 독립 파일(package-private)로 옮겨 서비스 → 스케줄러 역방향 의존을 없앴다(중첩 record 대신 독립 파일 선택, 이후 발행 측 정렬에서 `ShipmentEventRepository` 중첩 record로 다시 옮김). 이름과 `String orderId` 타입은 유지했다. `./gradlew test --rerun-tasks` 전체 46개 통과.
- 5번 순서 결정 (2026-12-16): 발행 측을 먼저 `String orderId` record로 바꾸면 저장 payload가 `{"orderId": "1"}`(문자열)로 바뀐다. 3단계 형식 `{"orderId": 1}`을 지키기 위해 타입 변경 → 발행 측 정렬 순서로 진행한다.
- 5번 타입 변경 (2026-12-16): `ShipmentCreation.orderId`를 `Long`으로 바꾸고 `Long.valueOf`를 없앴다. 먼저 경계 입력의 현재 동작을 테스트로 고정했다(`ShipmentSchedulerFailTest`: `{"orderId": null}`, `{}`, `{"orderId": 1.5}` → 출고 없이 실패 기록 / `ShipmentSchedulerTest`: `{"orderId": "12"}` → 출고 생성). 타입만 바꾸면 null·빈 객체는 `orderId = null`로, `1.5`는 1로 잘려 통과하는 것을 확인했다(Jackson 3.1.5). 현재 동작을 유지하려고 `parseOrderId`에서 null이면 예외를 던지고, 이 해석에서만 `DeserializationFeature.ACCEPT_FLOAT_AS_INT`를 끈다. 숫자 문자열 `"12"`는 Jackson 기본 변환으로 계속 성공한다. `./gradlew test --rerun-tasks` 전체 50개 통과.
- 5번 발행 측 정렬 (2026-12-16):
  - payload 쓰기·읽기를 `ShipmentEventRepository`에 모았다. `ShipmentCreation`은 이 클래스의 private 중첩 record로 옮겼다(4·5번에서 만든 독립 파일은 삭제). payload 형식은 리포지토리만 안다. private 중첩 record도 Jackson 직렬화·역직렬화가 동작함을 테스트로 확인했다.
  - null 검사는 서비스의 `try` 안에 둔다(`readOrderId`가 null을 돌려주면 예외 → 기존 실패 기록 경로). compact constructor로 record에 두는 안을 시도했다가 되돌렸다. 발행은 `Map.of` + `new ObjectMapper()` 대신 주입 `ObjectMapper`로 `ShipmentCreation`을 직렬화하고, 읽기는 `readOrderId(payload)`(소수 거부 설정 포함)로 옮겼다. 서비스는 Jackson에 의존하지 않는다. `ShipmentEventRepository`에 `@Transactional` 메서드가 있어 프록시로 호출되므로 `readOrderId`는 public으로 두었다.
  - 변경 전에 `ShipmentEventRepositoryTest`로 저장 payload가 `{"orderId": 1}`(정수)인지 고정했고, 기록한 payload를 다시 읽으면 같은 주문 ID가 나오는지 검증했다. `./gradlew test --rerun-tasks` 전체 52개 통과.
  - 이름 참고: `ShipmentEventRepository`가 payload 해석까지 맡게 되어 "리포지토리"보다 넓은 역할이 됐다. 이름 변경은 하지 않았다.
- 9번 중 이벤트 타입 문자열 (2026-12-16): 상수(A), 상수 + 조회를 리포지토리로(B), enum(C) 중 C를 선택했다. `common`에 `OutboxEventType` enum(`SHIPMENT_CREATION_REQUESTED`)을 두고 `OutboxEvent.eventType`을 `@Enumerated(STRING)`로 바꿨다. `findByEventTypeAndStatus`, 발행 측, 스케줄러, 테스트의 문자열을 enum으로 교체했다.
  - DB 값은 그대로다. 변경 전에 `ShipmentEventRepositoryTest`에 저장된 `event_type` 문자열이 `'SHIPMENT_CREATION_REQUESTED'`인지 SQL로 확인하는 테스트를 추가했다. 마이그레이션은 필요 없다.
  - `ShipmentSchedulerTest`의 "다른 타입 이벤트는 처리하지 않는다" 검증은 enum에 없는 `'TEST'` 타입을 엔티티로 만들 수 없어, `jdbcTemplate`으로 직접 저장하고 SQL로 확인하도록 바꿨다.
  - 남은 위험: enum에 없는 `event_type` 행을 JPA로 읽으면(예: `findAll`, `findById`) 매핑 예외가 난다. 현재 운영 코드는 타입 조건으로만 조회하므로 해당 행을 읽지 않는다.
  - `./gradlew test --rerun-tasks` 전체 53개 통과.
- 9번 a·b·c (2026-12-17):
  - 주석 `// 이번 시도 횟수 반영`, `// 이미 출고 생성이 되어있을 경우`를 지웠다. `increaseAttempt()`, `hasShipmentOf()` 이름으로 의미가 드러난다.
  - `hasShipmentOf` 반환 타입을 `Boolean`에서 `boolean`으로 바꿨다. `ShipmentSchedulerFailTest`의 스텁(`thenReturn(false)`)은 그대로 동작한다.
  - `orElseThrow()`에 메시지를 줬다. 예외 타입은 `NoSuchElementException` 그대로 두고 메시지에 `eventId`를 담는다. 스케줄러의 `catch (Exception)` 동작은 같다. 변경 전에 `ShipmentSchedulerTest`에 이벤트가 없을 때 예외 메시지에 `eventId=-1`이 들어가는지 확인하는 테스트를 추가해 실패를 확인했다.
  - `./gradlew test --rerun-tasks` 전체 54개 통과.
- 남은 항목: 3번(보류). 1·2·4·5·6·7·10번과 9번 전체는 해소됐다(9번 `createShipment`의 `@Transactional` 자기 호출은 10번 적용 때 어노테이션을 빼며 해소). 8번은 정책 때문에 하지 않기로 했다.

## 7. 시각 획득 일원화 — 정책 확인 필요

`LocalDateTime.now()`가 메서드 안 네 군데(68, 76, 87, 93행)에 있고, 실행 경로마다 그중 한 곳만 불린다. 그래서 지금도 문제는 없다. 선택지는 두 가지다.

- (a) 그대로 둔다.
- (b) `Clock`을 주입해 `now()`를 테스트에서 고정할 수 있게 한다. → 동작 보존, 테스트에서 `isNotNull()` 대신 정확한 시각을 검증할 수 있다.

`now()` 대신 `evaluationTime`을 쓰는 것은 0-4 결정을 바꾸는 **동작 변경**이므로 리팩토링 범위가 아니다.

**적용 (2026-12-17, 브랜치 `refactor/ship-1/clock`): (b) 선택.**

- 범위: `createShipmentFromEvent`의 완료·실패 시각 4곳과 `ShipmentScheduler.run`의 `evaluationTime`. `ShipmentService`의 출고 완료 시각(`setShippedAt`), `OutboxEvent` 생성자의 `createdAt`, 주문·결제 서비스의 `now()`는 범위 밖이라 그대로 뒀다.
- `common.ClockConfig`에 `Clock.systemDefaultZone()` 빈을 등록하고 두 클래스가 주입받아 `LocalDateTime.now(clock)`을 쓴다. 0-4 결정(재시도 판단은 `evaluationTime`, 완료·실패 시각은 발생 시점의 현재 시각)은 그대로다.
- 테스트: 시각을 검증하는 클래스(`ShipmentSchedulerTest`, `ShipmentSchedulerFailTest`, `ShipmentSchedulerDuplicateHandlingTest`)에만 `@MockitoBean Clock`을 두고, 공통 헬퍼 `ShipmentSchedulerTestSupport.fixClock`으로 현재 시각을 고정했다. `isNotNull()`·`isAfter()` 검증을 고정 시각과 같은지(`isEqualTo`) 보는 검증으로 바꿨다. `run()`이 `Clock`으로 재시도 대기를 판단하는지 확인하는 테스트(`스케줄러는_Clock의_현재_시각으로_재시도_대기를_판단한다`)를 추가했다. 운영 코드를 바꾸기 전에 이 10개가 실패하는 것을 확인했다.
- `ShipmentSchedulerConcurrencyTest`, `PaymentApiTest`는 실제 시계를 그대로 쓴다. `PaymentApiTest`의 `lastFailedAt` 검증은 `isNotNull()` 그대로다.
- `./gradlew test --rerun-tasks` 전체 55개 통과.

## 8. 예외 범위 — 동작 변경

두 `catch`가 모두 `Exception`을 잡는다.

- payload 쪽을 `JacksonException | NumberFormatException`으로 좁히거나, 출고 생성 쪽을 `BusinessException`으로 좁히면 예상 밖 예외가 메서드 밖으로 나가 트랜잭션이 롤백되고 시도 횟수가 남지 않는다. 5-1 "모든 실패에 동일한 재시도 정책" 결정과 어긋난다.
- **이번 리팩토링에서는 손대지 않는 것을 권장**하고, 필요하면 정책 논의로 분리한다.

**결정 (2026-12-17): 하지 않는다 — 정책 때문.**

- 시도해 본 것(커밋하지 않고 되돌림): payload 쪽 `catch`를 `JacksonException | IllegalArgumentException`으로, 출고 생성 쪽을 `BusinessException`으로 좁혔다. 출고 생성 중 `IllegalStateException`이 나면 시도 횟수 0·`lastFailedAt` 없음·`PENDING`으로 남는 것을 테스트로 확인했고(변경 전 실패, 변경 후 통과), 기존 테스트는 그대로 통과했다.
- 하지 않는 이유: 예상 밖 예외가 메서드 밖으로 나가면 트랜잭션이 롤백되어 시도 횟수와 실패 시각이 남지 않는다. 그러면 재시도 한도(6회)와 간격(10분)이 적용되지 않아, 같은 버그가 반복되는 이벤트를 스케줄러가 매 실행(10초)마다 끝없이 다시 시도한다. 3단계의 "모든 실패에 같은 재시도 정책"(5-1) 결정과 어긋난다.
- 다시 검토할 조건: 실패를 새 트랜잭션에서 기록하는 후속 작업(F 후보)으로 롤백돼도 시도 횟수가 남게 되면, 버그성 예외를 업무 실패와 구분하는 목적으로 다시 볼 수 있다.

## 9. 작은 정리 — 동작 보존

- `orElseThrow()`(44행): 이벤트가 없을 때 `NoSuchElementException`이 나간다. 스케줄러가 잡으므로 동작상 문제는 없다. 의미를 드러내려면 메시지나 전용 예외를 준다. 우선순위 낮음.
- `hasShipmentOf`의 반환 타입 `Boolean` → `boolean`. 0-2 스텁(`thenReturn(false)`)과 호환된다.
- `createShipment`의 `@Transactional`은 `createShipmentFromEvent` 안에서 `this`로 호출될 때 프록시를 거치지 않아 효과가 없다. 외부(테스트 헬퍼 `IntegrationTest.createShipment`)에서 직접 부를 때만 의미가 있다. 동작은 맞지만 오해하기 쉬우므로 알고 넘어가거나 주석 대신 구조로 드러낼지 정한다.
- 주석 `// 이번 시도 횟수 반영`, `// 이미 출고 생성이 되어있을 경우`: 2·6번으로 메서드 이름이 생기면 지운다.
- 이벤트 타입 문자열 `"SHIPMENT_CREATION_REQUESTED"`이 발행 측·스케줄러·테스트에 흩어져 있다(대상 메서드 밖). 상수로 모을지 선택.

## 10. 책임 분리 — 범위 큼, 선택

`ShipmentService`가 출고 도메인 로직(생성·피킹·패킹·출고)과 아웃박스 이벤트 처리(잠금·재시도 정책·상태 기록)를 함께 갖는다. `createShipmentFromEvent`와 재시도 정책을 별도 클래스(이벤트 처리기)로 옮기고 `ShipmentService`에는 `createShipment`만 남기는 방법이 있다.

- 장점: 재시도 정책과 출고 도메인이 분리된다. 4단계(창고 추가·분할 출고)에서 `createShipment`가 바뀌어도 이벤트 처리 코드는 그대로 둘 수 있다.
- 비용: 0-2 스파이 스텁 대상이 바뀌어 `ShipmentSchedulerFailTest`를 크게 고쳐야 한다. 트랜잭션 경계(`@Transactional`이 붙는 메서드)도 새 클래스로 옮겨야 한다.
- 이번 PR에서 할지, 4단계 시작 시점으로 미룰지 사용자가 정한다.

**결정 (2026-12-17): 4단계 시작 직전에 별도 리팩토링 PR로 한다.**

- 이유: 지금은 바뀌는 쪽이 없어 분리 효과가 당장 드러나지 않고, 테스트 수정·트랜잭션 경계 이동 비용만 든다. 4단계(창고 추가·분할 출고)에서는 출고 도메인 쪽이 바뀔 가능성이 커서, 그 직전에 나누면 4단계 PR의 변경이 출고 도메인에 집중된다.
- 4단계 PR과 섞지 않고 먼저 머지한다.

**진행 방식 (2026-12-17): 4단계를 4-1·4-2로 나누고 각각 새 이슈·티켓키로 진행한다.**

- 4-1 `[OUTBOX-1]` ([#11](https://github.com/sshyuny/oms-wms-lab/issues/11)): 이 10번 리팩토링(이벤트 처리기 분리). 브랜치 `refactor/outbox-1/...`.
- 4-2 `[WH-1]`: 4단계 본 과제(두 번째 창고 추가, 분할 출고). 브랜치 `feature/wh-1/...`.
- 4-1을 먼저 머지한 뒤 4-2를 시작한다. 3단계 후속 작업은 그 뒤로 미룬다.

**적용 (2026-12-18, 브랜치 `refactor/outbox-1/split-event-processing`, `b430fe3`)**

- `shipment.ShipmentEventProcessor`(`@Component`)를 만들고 `createShipmentFromEvent` 흐름 전체와 트랜잭션 경계를 옮겼다. 메서드 이름과 흐름은 그대로다. 흐름에서만 쓰던 의존성(`OutboxEventJpaRepository`, `ShipmentEventRepository`, `Clock`)도 함께 옮겼다. 정책 값과 판단식은 6번(C)으로 이미 `OutboxEvent`에 있어 범위 밖이다.
- `ShipmentService`에는 `createShipment`, `hasShipmentOf`, 조회, 피킹·패킹·출고만 남는다. 스케줄러는 처리기를 호출하고, 처리기가 `ShipmentService`를 호출한다.
- 패키지는 `shipment`로 정했다. payload 형식이 출고 이벤트 전용이고 `ShipmentEventRepository`와 같은 패키지다. `common`에 두면 `common`이 `shipment`에 의존하게 된다.
- 트랜잭션 경계:
  - 분리만 하면 처리기 → `createShipment` 호출이 프록시를 거쳐 `@Transactional`이 처음으로 적용된다. 업무 예외(`WAREHOUSE_SUSPENDED`)가 참여 트랜잭션을 rollback-only로 표시하고, 처리기가 `catch`로 잡아도 커밋 때 `UnexpectedRollbackException`으로 전체가 롤백되어 시도 횟수·`lastFailedAt`이 남지 않았다. `PaymentApiTest.창고가_중지돼있어도_결제가_완료된다`가 실패했다(시도 횟수 기대 1, 실제 0).
  - A 선택: `createShipment`에서 `@Transactional`을 빼고, 클래스 수준 `@Transactional(readOnly = true)`를 조회 메서드 3개로 내렸다. `createShipment`는 호출한 쪽의 트랜잭션에서 실행되고 예외에 롤백 표시를 하지 않아, 분리 전과 같다.
  - 버린 대안 B(검토만): `noRollbackFor = BusinessException.class`. 업무 예외가 아닌 런타임 예외는 여전히 롤백되어 5-1 "모든 실패에 같은 재시도 정책"과 어긋난다.
  - 실패를 별도 트랜잭션에서 기록하는 정책 변경(F 후보)은 동작 변경이라 [#12](https://github.com/sshyuny/oms-wms-lab/issues/12) `[OUTBOX-2]`로 분리했다.
- 테스트: `ShipmentSchedulerTest`의 직접 호출만 처리기로 바꿨다. `ShipmentSchedulerFailTest`의 스파이 스텁(`createShipment`, `hasShipmentOf`)은 그대로 동작한다. 다만 이 테스트는 위 회귀가 있는 상태에서도 통과했고, 회귀는 실제로 창고를 중지시키는 `PaymentApiTest`(테스트 메서드에 `@Transactional` 없음)만 잡았다.
  - 원인 (2026-12-18 확인): 스텁 예외도 rollback-only를 표시한다. `@MockitoSpyBean`은 프록시 → 스파이 → 원본 구조라 스텁 예외도 트랜잭션 인터셉터를 지난다. 회귀를 가린 것은 테스트 메서드의 `@Transactional`이다. 처리기 트랜잭션이 테스트 트랜잭션에 참여해 실제 커밋이 일어나지 않으므로 `UnexpectedRollbackException`이 나지 않고, 테스트는 같은 영속성 컨텍스트에서 메모리에 반영된 값을 읽는다. 처음에는 "스텁 예외가 프록시를 거치지 않는다"고 추정했지만 틀렸다.
  - 실험(`첫_시도가_실패하면_실패_시각과_시도_횟수를_기록한다` 한 개, 실험 후 코드는 되돌림): A안 전 + 테스트 `@Transactional` 있음 → 통과 / A안 전 + 없음(`em.flush`·`em.clear`도 제거) → 실패(`lastFailedAt` null), `UnexpectedRollbackException` 로그 있음 / A안 + 없음 → 통과.
- `./gradlew test --rerun-tasks` 전체 55개 통과.

## 권장 순서 (동작 보존 항목만)

1. 6번 방향 결정(상태 변경을 서비스에 둘지 엔티티로 옮길지) — 코드 변경 없음
2. 3번 가드절 추출 + 재시도 간격 상수화
3. 2번 한도 판단 추출
4. 4번 payload 해석 추출, 5번 record 위치 이동
5. 1번 실패 기록 통합
6. 9번 작은 정리
7. (선택) 10번 책임 분리

각 단계마다 `./gradlew test`를 돌려 기존 29개 테스트가 그대로 통과하는지 확인한다. 동작 변경 항목(5번 타입, 7번 `evaluationTime`, 8번)은 이 순서에서 뺐다.

## 현재 테스트가 덮는 분기

리팩토링 안전망으로 쓸 수 있는지 확인한 결과다. 모든 분기에 테스트가 있다.

| 분기 | 테스트 |
|---|---|
| 마지막 실패 후 10분 미경과 → 건너뜀 / 정확히 10분 → 재시도 | `ShipmentSchedulerFailTest.마지막_실패로부터_10분이_지난_이벤트만_재시도한다` |
| `PENDING` 아님 → 건너뜀 | `ShipmentSchedulerTest.PENDING_상태의_출고_생성_요청만_처리한다`, `ShipmentSchedulerDuplicateHandlingTest.이벤트_상태가_ALREADY_PROCESSED면_처리하지_않는다`, `ShipmentSchedulerFailTest.시도_한도에_도달했거나_FAILED인_이벤트는_재시도하지_않는다` |
| 저장된 횟수 6 → `FAILED` | `ShipmentSchedulerFailTest.시도_한도에_도달했거나_FAILED인_이벤트는_재시도하지_않는다` |
| payload 변환 실패 (일반 / 6번째) | `ShipmentSchedulerFailTest.페이로드_변환에_실패하면_...`, `여섯번째_시도에서_페이로드_변환에_실패하면_FAILED로_전환한다` |
| 이미 출고 있음 → `ALREADY_PROCESSED` | `ShipmentSchedulerDuplicateHandlingTest.이미_출고가_있으면_...` |
| 출고 생성 실패 (횟수별) | `ShipmentSchedulerFailTest.첫_시도가_실패하면_...`, `재시도_횟수와_출고_생성_결과에_따라_이벤트_상태를_갱신한다`(파라미터화) |
| 성공 → `PROCESSED` | `ShipmentSchedulerTest`, `PaymentApiTest` |
| 동시 실행 | `ShipmentSchedulerConcurrencyTest` 2개 |
| 리포지토리 안 DB 예외 → `PENDING` 유지 | `ShipmentSchedulerFailTest.한_이벤트의_처리에_실패해도_다른_이벤트를_처리한다` |

빈틈: 모든 테스트가 스케줄러를 거쳐 간접 호출한다. 리팩토링 자체에는 충분하다. 5번 타입 변경을 할 경우에만 `{"orderId": "12"}`(문자열 숫자) 입력 테스트가 추가로 필요하다.
