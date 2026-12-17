package com.sshyuny.omswms.shipment;

import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createRetryEvent;
import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createShipmentEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.common.BusinessException;
import com.sshyuny.omswms.common.ErrorCode;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventType;
import com.sshyuny.omswms.common.OutboxEventStatus;
import com.sshyuny.omswms.warehouse.WarehouseStatus;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerFailTest extends ShipmentSchedulerTestSupport {
    
    @Autowired
    ShipmentScheduler sut;
    @Autowired
    EntityManager em;
    @MockitoSpyBean
    ShipmentService shipmentService;
    @MockitoBean
    Clock clock;

    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 18, 20, 7);

    @BeforeEach
    void setUp() {
        fixClock(clock, NOW);
    }

    @Test
    @Transactional
    void 첫_시도가_실패하면_실패_시각과_시도_횟수를_기록한다() {
        // given
        willThrow(new BusinessException(ErrorCode.WAREHOUSE_SUSPENDED))
            .given(shipmentService)
            .createShipment(any());

        OutboxEvent event = createShipmentEvent(1L);
        outboxEventJpaRepository.save(event);
        
        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(event.getId());
        assertThat(savedEvent.getLastFailedAt()).isEqualTo(NOW);
        assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
    }

    @Test
    @Transactional
    void 스케줄러는_Clock의_현재_시각으로_재시도_대기를_판단한다() {
        // given
        OutboxEvent retryWaitingEvent = createRetryEvent(1L, 1, NOW.minusMinutes(9));
        outboxEventJpaRepository.save(retryWaitingEvent);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(retryWaitingEvent.getId());
        assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
    }

    @Test
    @Transactional
    void 마지막_실패로부터_10분이_지난_이벤트만_재시도한다() {
        // given
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime createdTime = evaluationTime.minusHours(1);

        // 실행시간보다 10분 전 실패한 이벤트
        OutboxEvent retryDueEvent = createRetryEvent(1L, 1, evaluationTime.minusSeconds(10 * 60));
        retryDueEvent.setCreatedAt(createdTime);
        // 실행시간보다 9분 59초 전 실패한 이벤트
        OutboxEvent retryWaitingEvent = createRetryEvent(2L, 1, evaluationTime.minusSeconds(10 * 60 - 1));
        retryWaitingEvent.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(retryDueEvent);
        outboxEventJpaRepository.save(retryWaitingEvent);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent eventAtRetryBoundary = findEvent(retryDueEvent.getId());
        OutboxEvent eventBeforeRetryBoundary = findEvent(retryWaitingEvent.getId());
        assertThat(eventAtRetryBoundary.getAttemptCount()).isEqualTo(2);
        assertThat(eventBeforeRetryBoundary.getAttemptCount()).isEqualTo(1);
    }

    @ParameterizedTest(name = "기존 {0}회, 창고 {1} → {2}, 누적 {3}회")
    @CsvSource({
        "5, SUSPENDED, FAILED,    6",
        "5, ACTIVE,    PROCESSED, 6",
        "4, SUSPENDED, PENDING,   5"
    })
    @Transactional
    void 재시도_횟수와_출고_생성_결과에_따라_이벤트_상태를_갱신한다(
            int previousAttempts, WarehouseStatus warehouseStatus,
            OutboxEventStatus expectedStatus, int expectedAttempts) {
        // given
        Long orderId = 1L;
        if (warehouseStatus == WarehouseStatus.SUSPENDED) {
            willThrow(new BusinessException(ErrorCode.WAREHOUSE_SUSPENDED))
                .given(shipmentService)
                .createShipment(orderId);
        }
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        OutboxEvent event = createRetryEvent(orderId, previousAttempts, evaluationTime.minusSeconds(10 * 60 + 10));
        event.setCreatedAt(evaluationTime.minusHours(1));
        outboxEventJpaRepository.save(event);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(event.getId());
        assertThat(savedEvent.getStatus()).isEqualTo(expectedStatus);
        assertThat(savedEvent.getAttemptCount()).isEqualTo(expectedAttempts);
    }

    @Test
    @Transactional
    void 페이로드_변환에_실패하면_실패를_기록하고_정상_이벤트도_처리한다() {
        OutboxEvent invalidPayload = new OutboxEvent(OutboxEventType.SHIPMENT_CREATION_REQUESTED, "[]");
        OutboxEvent invalidOrderId = new OutboxEvent(OutboxEventType.SHIPMENT_CREATION_REQUESTED, """
            {"orderId": "invalid"}
        """);
        OutboxEvent validEvent = createShipmentEvent(3L);
        outboxEventJpaRepository.saveAll(List.of(invalidPayload, invalidOrderId, validEvent));

        sut.run();

        em.flush();
        em.clear();

        for (OutboxEvent failedEvent : List.of(invalidPayload, invalidOrderId)) {
            OutboxEvent savedEvent = findEvent(failedEvent.getId());
            assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
            assertThat(savedEvent.getLastFailedAt()).isEqualTo(NOW);
            assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        }
        OutboxEvent savedValidEvent = findEvent(validEvent.getId());
        assertThat(savedValidEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        verify(shipmentService).createShipment(3L);
    }

    @ParameterizedTest(name = "payload {0}")
    @ValueSource(strings = {
        "{\"orderId\": null}",
        "{}",
        "{\"orderId\": 1.5}"
    })
    @Transactional
    void 주문_ID가_없거나_정수가_아니면_출고를_만들지_않고_실패를_기록한다(String payload) {
        OutboxEvent event = new OutboxEvent(OutboxEventType.SHIPMENT_CREATION_REQUESTED, payload);
        outboxEventJpaRepository.save(event);

        sut.run();

        em.flush();
        em.clear();

        OutboxEvent savedEvent = findEvent(event.getId());
        assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
        assertThat(savedEvent.getLastFailedAt()).isEqualTo(NOW);
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        verify(shipmentService, never()).createShipment(any());
    }

    @Test
    @Transactional
    void 여섯번째_시도에서_페이로드_변환에_실패하면_FAILED로_전환한다() {
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 6);
        LocalDateTime previousFailureTime = evaluationTime.minusMinutes(10);
        OutboxEvent event = new OutboxEvent(OutboxEventType.SHIPMENT_CREATION_REQUESTED, "[]");
        event.setAttemptCount(5);
        event.setLastFailedAt(previousFailureTime);
        outboxEventJpaRepository.save(event);

        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        OutboxEvent savedEvent = findEvent(event.getId());
        assertThat(savedEvent.getAttemptCount()).isEqualTo(6);
        assertThat(savedEvent.getLastFailedAt()).isEqualTo(NOW);
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
    }

    @Test
    @Transactional
    void 시도_한도에_도달했거나_FAILED인_이벤트는_재시도하지_않는다() {
        // given
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime lastFailedAt = evaluationTime.minusSeconds(10*60+10);
        LocalDateTime createdTime = evaluationTime.minusHours(1);

        // 전체 시도 횟수가 6번째이면서 상태가 PENDING인 이벤트 (로직상 불가능한 상태의 이벤트 가정)
        OutboxEvent pendingAtLimit = createRetryEvent(1L, 6, lastFailedAt);
        pendingAtLimit.setCreatedAt(createdTime);
        // 상태가 FAILED이면서 전체 시도 횟수가 4번째인 이벤트 (로직상 불가능한 상태의 이벤트 가정)
        OutboxEvent failedBelowLimit = createRetryEvent(2L, 4, lastFailedAt);
        failedBelowLimit.setStatus(OutboxEventStatus.FAILED);
        failedBelowLimit.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(pendingAtLimit);
        outboxEventJpaRepository.save(failedBelowLimit);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent eventAtAttemptLimit = findEvent(pendingAtLimit.getId());
        OutboxEvent alreadyFailedEvent = findEvent(failedBelowLimit.getId());
        assertThat(eventAtAttemptLimit.getAttemptCount()).isEqualTo(6);
        assertThat(eventAtAttemptLimit.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(alreadyFailedEvent.getAttemptCount()).isEqualTo(4);
    }

    @Test
    void 한_이벤트의_처리에_실패해도_다른_이벤트를_처리한다() {
        // given
        Long existingShipmentOrderId = 1L;
        Long newOrderId = 2L;
        LocalDateTime createdTime = LocalDateTime.of(2026, 11, 18, 20, 06);

        OutboxEvent duplicateRequest = createShipmentEvent(existingShipmentOrderId);
        duplicateRequest.setCreatedAt(createdTime);
        OutboxEvent newRequest = createShipmentEvent(newOrderId);
        newRequest.setCreatedAt(createdTime);
        outboxEventJpaRepository.saveAll(List.of(duplicateRequest, newRequest));

        createShipment(existingShipmentOrderId);
        when(shipmentService.hasShipmentOf(existingShipmentOrderId)).thenReturn(false);

        // when
        sut.run();

        // then
        OutboxEvent duplicateShipmentEvent = findEvent(duplicateRequest.getId());
        OutboxEvent validEvent = findEvent(newRequest.getId());
        assertThat(duplicateShipmentEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(validEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(validEvent.getProcessedAt()).isEqualTo(NOW);
    }

}
