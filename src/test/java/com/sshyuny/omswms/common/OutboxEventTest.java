package com.sshyuny.omswms.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class OutboxEventTest {

    private static final LocalDateTime EVALUATION_TIME = LocalDateTime.of(2026, 11, 18, 20, 6);
    private static final Duration RETRY_INTERVAL = Duration.ofMinutes(10);
    private static final int MAX_ATTEMPTS = 6;

    private OutboxEvent createEvent() {
        return new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
    }

    @Test
    void 실패한_적이_없으면_재시도_대기_중이_아니다() {
        OutboxEvent event = createEvent();

        assertThat(event.isWaitingRetry(EVALUATION_TIME, RETRY_INTERVAL)).isFalse();
    }

    @Test
    void 마지막_실패_후_재시도_간격이_지나지_않았으면_재시도_대기_중이다() {
        OutboxEvent event = createEvent();
        event.setLastFailedAt(EVALUATION_TIME.minus(RETRY_INTERVAL).plusSeconds(1));

        assertThat(event.isWaitingRetry(EVALUATION_TIME, RETRY_INTERVAL)).isTrue();
    }

    @Test
    void 마지막_실패_후_정확히_재시도_간격이_지났으면_재시도_대기_중이_아니다() {
        OutboxEvent event = createEvent();
        event.setLastFailedAt(EVALUATION_TIME.minus(RETRY_INTERVAL));

        assertThat(event.isWaitingRetry(EVALUATION_TIME, RETRY_INTERVAL)).isFalse();
    }

    @Test
    void 생성_직후에는_PENDING이다() {
        assertThat(createEvent().isPending()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = OutboxEventStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void PENDING이_아닌_상태는_PENDING이_아니다(OutboxEventStatus status) {
        OutboxEvent event = createEvent();
        event.setStatus(status);

        assertThat(event.isPending()).isFalse();
    }

    @Test
    void 시도_횟수가_한도보다_작으면_한도에_도달하지_않았다() {
        OutboxEvent event = createEvent();
        event.setAttemptCount(MAX_ATTEMPTS - 1);

        assertThat(event.hasReachedLimit(MAX_ATTEMPTS)).isFalse();
    }

    @Test
    void 시도_횟수가_한도_이상이면_한도에_도달했다() {
        OutboxEvent event = createEvent();
        event.setAttemptCount(MAX_ATTEMPTS);

        assertThat(event.hasReachedLimit(MAX_ATTEMPTS)).isTrue();
    }

    @Test
    void 시도_횟수를_1_증가시킨다() {
        OutboxEvent event = createEvent();

        event.increaseAttempt();

        assertThat(event.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void 처리_완료로_표시하면_상태와_처리_시각을_기록한다() {
        OutboxEvent event = createEvent();

        event.markProcessed(EVALUATION_TIME);

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(event.getProcessedAt()).isEqualTo(EVALUATION_TIME);
    }

    @Test
    void 중복_처리로_표시하면_상태와_처리_시각을_기록한다() {
        OutboxEvent event = createEvent();

        event.markAlreadyProcessed(EVALUATION_TIME);

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.ALREADY_PROCESSED);
        assertThat(event.getProcessedAt()).isEqualTo(EVALUATION_TIME);
    }

    @Test
    void 실패로_표시하면_상태만_FAILED로_바뀐다() {
        OutboxEvent event = createEvent();

        event.markFailed();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(event.getProcessedAt()).isNull();
        assertThat(event.getLastFailedAt()).isNull();
    }

    @Test
    void 한도_전에_실패를_기록하면_마지막_실패_시각만_바뀐다() {
        OutboxEvent event = createEvent();
        event.setAttemptCount(MAX_ATTEMPTS - 1);

        event.recordFailure(EVALUATION_TIME, MAX_ATTEMPTS);

        assertThat(event.getLastFailedAt()).isEqualTo(EVALUATION_TIME);
        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
    }

    @Test
    void 한도에_도달한_시도의_실패를_기록하면_FAILED로_바뀐다() {
        OutboxEvent event = createEvent();
        event.setAttemptCount(MAX_ATTEMPTS);

        event.recordFailure(EVALUATION_TIME, MAX_ATTEMPTS);

        assertThat(event.getLastFailedAt()).isEqualTo(EVALUATION_TIME);
        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
    }
}
