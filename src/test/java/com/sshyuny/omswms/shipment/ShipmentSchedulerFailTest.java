package com.sshyuny.omswms.shipment;

import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createRetryEvent;
import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createShipmentEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.IntegrationTest;
import com.sshyuny.omswms.common.BusinessException;
import com.sshyuny.omswms.common.ErrorCode;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerFailTest extends IntegrationTest {
    
    @Autowired
    ShipmentScheduler sut;
    @Autowired
    EntityManager em;
    @Autowired 
    OutboxEventJpaRepository outboxEventJpaRepository;
    @Autowired
    ShipmentJpaRepository shipmentJpaRepository;
    @MockitoSpyBean
    ShipmentService shipmentService;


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
        OutboxEvent savedEvent = outboxEventJpaRepository.findById(event.getId()).get();
        assertThat(savedEvent.getLastFailedAt()).isNotNull();
        assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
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
        OutboxEvent eventAtRetryBoundary = outboxEventJpaRepository.findById(retryDueEvent.getId()).get();
        OutboxEvent eventBeforeRetryBoundary = outboxEventJpaRepository.findById(retryWaitingEvent.getId()).get();
        assertThat(eventAtRetryBoundary.getAttemptCount()).isEqualTo(2);
        assertThat(eventBeforeRetryBoundary.getAttemptCount()).isEqualTo(1);
    }

    @Test 
    @Transactional
    void 재시도에_성공하면_PROCESSED가_되고_여섯_번째까지_실패하면_FAILED가_된다() {
        // given
        willThrow(new BusinessException(ErrorCode.WAREHOUSE_SUSPENDED))
            .given(shipmentService)
            .createShipment(1L);
        willThrow(new BusinessException(ErrorCode.WAREHOUSE_SUSPENDED))
            .given(shipmentService)
            .createShipment(3L);
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime createdTime = evaluationTime.minusHours(1);

        // 전체 시도 횟수가 5번인 이벤트 & 이번 재시도에서 실패
        OutboxEvent failingFinalAttempt = createRetryEvent(1L, 5, evaluationTime.minusSeconds(10 * 60 + 10));
        failingFinalAttempt.setCreatedAt(createdTime);
        // 전체 시도 횟수가 5번인 이벤트 & 이번 재시도에서 성공
        OutboxEvent successfulFinalAttempt = createRetryEvent(2L, 5, evaluationTime.minusSeconds(10 * 60 + 10));
        successfulFinalAttempt.setCreatedAt(createdTime);
        // 전체 시도 횟수가 4번인 이벤트 & 이번 재시도에서 실패
        OutboxEvent failingFifthAttempt = createRetryEvent(3L, 4, evaluationTime.minusSeconds(10 * 60 + 10));
        failingFifthAttempt.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(failingFinalAttempt);
        outboxEventJpaRepository.save(successfulFinalAttempt);
        outboxEventJpaRepository.save(failingFifthAttempt);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent failedOnSixthAttempt = outboxEventJpaRepository.findById(failingFinalAttempt.getId()).get();
        OutboxEvent succeededOnSixthAttempt = outboxEventJpaRepository.findById(successfulFinalAttempt.getId()).get();
        OutboxEvent failedOnFifthAttempt = outboxEventJpaRepository.findById(failingFifthAttempt.getId()).get();
        assertThat(failedOnSixthAttempt.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(succeededOnSixthAttempt.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(failedOnFifthAttempt.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(failedOnSixthAttempt.getAttemptCount()).isEqualTo(6);
        assertThat(succeededOnSixthAttempt.getAttemptCount()).isEqualTo(6);
        assertThat(failedOnFifthAttempt.getAttemptCount()).isEqualTo(5);
    }

    @Test
    @Transactional
    void 페이로드_변환에_실패하면_실패를_기록하고_정상_이벤트도_처리한다() {
        OutboxEvent invalidPayload = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", "[]");
        OutboxEvent invalidOrderId = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": "invalid"}
        """);
        OutboxEvent validEvent = createShipmentEvent(3L);
        outboxEventJpaRepository.saveAll(List.of(invalidPayload, invalidOrderId, validEvent));

        sut.run();

        em.flush();
        em.clear();

        for (OutboxEvent failedEvent : List.of(invalidPayload, invalidOrderId)) {
            OutboxEvent savedEvent = outboxEventJpaRepository.findById(failedEvent.getId()).orElseThrow();
            assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
            assertThat(savedEvent.getLastFailedAt()).isNotNull();
            assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        }
        OutboxEvent savedValidEvent = outboxEventJpaRepository.findById(validEvent.getId()).orElseThrow();
        assertThat(savedValidEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        verify(shipmentService).createShipment(3L);
    }

    @Test
    @Transactional
    void 여섯번째_시도에서_페이로드_변환에_실패하면_FAILED로_전환한다() {
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 6);
        LocalDateTime previousFailureTime = evaluationTime.minusMinutes(10);
        OutboxEvent event = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", "[]");
        event.setAttemptCount(5);
        event.setLastFailedAt(previousFailureTime);
        outboxEventJpaRepository.save(event);

        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        OutboxEvent savedEvent = outboxEventJpaRepository.findById(event.getId()).orElseThrow();
        assertThat(savedEvent.getAttemptCount()).isEqualTo(6);
        assertThat(savedEvent.getLastFailedAt()).isAfter(previousFailureTime);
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
        pendingAtLimit.setStatus(OutboxEventStatus.PENDING);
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
        OutboxEvent eventAtAttemptLimit = outboxEventJpaRepository.findById(pendingAtLimit.getId()).get();
        OutboxEvent alreadyFailedEvent = outboxEventJpaRepository.findById(failedBelowLimit.getId()).get();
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
        duplicateRequest.setStatus(OutboxEventStatus.PENDING);
        duplicateRequest.setCreatedAt(createdTime);
        OutboxEvent newRequest = createShipmentEvent(newOrderId);
        newRequest.setStatus(OutboxEventStatus.PENDING);
        newRequest.setCreatedAt(createdTime);
        outboxEventJpaRepository.saveAll(List.of(duplicateRequest, newRequest));

        createShipment(existingShipmentOrderId);
        when(shipmentService.hasShipmentOf(existingShipmentOrderId)).thenReturn(false);

        // when
        sut.run();

        // then
        OutboxEvent duplicateShipmentEvent = outboxEventJpaRepository.findById(duplicateRequest.getId()).get();
        OutboxEvent validEvent = outboxEventJpaRepository.findById(newRequest.getId()).get();
        assertThat(duplicateShipmentEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(validEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(validEvent.getProcessedAt()).isNotNull();
    }

}
