package com.sshyuny.omswms.shipment;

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
    void 처리중_첫번째로_실패하면_실패표시를_해둔다() {
        // given
        willThrow(new BusinessException(ErrorCode.WAREHOUSE_SUSPENDED))
            .given(shipmentService)
            .createShipment(any());

        OutboxEvent outboxEvent1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
        outboxEventJpaRepository.save(outboxEvent1);
        
        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = outboxEventJpaRepository.findById(outboxEvent1.getId()).get();
        assertThat(savedEvent.getLastFailedAt()).isNotNull();
        assertThat(savedEvent.getAttemptCount()).isEqualTo(1);
    }

    @Test
    @Transactional
    void 실패로부터_적정시점이_지나야_재시도를_한다() {
        // given
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime createdTime = evaluationTime.minusHours(1);

        // 실행시간보다 10분 전 실패한 이벤트
        OutboxEvent outboxEvent1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
        outboxEvent1.setAttemptCount(1);
        outboxEvent1.setLastFailedAt(evaluationTime.minusSeconds(10*60));
        outboxEvent1.setCreatedAt(createdTime);
        // 실행시간보다 9분 59초 전 실패한 이벤트
        OutboxEvent outboxEvent2 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 2}
        """);
        outboxEvent2.setAttemptCount(1);
        outboxEvent2.setLastFailedAt(evaluationTime.minusSeconds(10*60-1));
        outboxEvent2.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(outboxEvent1);
        outboxEventJpaRepository.save(outboxEvent2);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent eventAtRetryBoundary = outboxEventJpaRepository.findById(outboxEvent1.getId()).get();
        OutboxEvent eventBeforeRetryBoundary = outboxEventJpaRepository.findById(outboxEvent2.getId()).get();
        assertThat(eventAtRetryBoundary.getAttemptCount()).isEqualTo(2);
        assertThat(eventBeforeRetryBoundary.getAttemptCount()).isEqualTo(1);
    }

    @Test 
    @Transactional
    void 재시도_횟수와_시도결과에_따라_다른_이벤트상태값을_가진다() {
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
        OutboxEvent outboxEvent1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
        outboxEvent1.setAttemptCount(5);
        outboxEvent1.setLastFailedAt(evaluationTime.minusSeconds(10*60+10));
        outboxEvent1.setCreatedAt(createdTime);
        // 전체 시도 횟수가 5번인 이벤트 & 이번 재시도에서 성공
        OutboxEvent outboxEvent2 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 2}
        """);
        outboxEvent2.setAttemptCount(5);
        outboxEvent2.setLastFailedAt(evaluationTime.minusSeconds(10*60+10));
        outboxEvent2.setCreatedAt(createdTime);
        // 전체 시도 횟수가 4번인 이벤트 & 이번 재시도에서 실패
        OutboxEvent outboxEvent3 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 3}
        """);
        outboxEvent3.setAttemptCount(4);
        outboxEvent3.setLastFailedAt(evaluationTime.minusSeconds(10*60+10));
        outboxEvent3.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(outboxEvent1);
        outboxEventJpaRepository.save(outboxEvent2);
        outboxEventJpaRepository.save(outboxEvent3);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent failedOnSixthAttempt = outboxEventJpaRepository.findById(outboxEvent1.getId()).get();
        OutboxEvent succeededOnSixthAttempt = outboxEventJpaRepository.findById(outboxEvent2.getId()).get();
        OutboxEvent failedOnFifthAttempt = outboxEventJpaRepository.findById(outboxEvent3.getId()).get();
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
        OutboxEvent validEvent = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 3}
        """);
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
    void 재시도를_중단_기준을_확인한다() {
        // given
        LocalDateTime evaluationTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime lastFailedAt = evaluationTime.minusSeconds(10*60+10);
        LocalDateTime createdTime = evaluationTime.minusHours(1);

        // 전체 시도 횟수가 6번째이면서 상태가 PENDING인 이벤트 (로직상 불가능한 상태의 이벤트 가정)
        OutboxEvent outboxEvent1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
        outboxEvent1.setAttemptCount(6);
        outboxEvent1.setStatus(OutboxEventStatus.PENDING);
        outboxEvent1.setLastFailedAt(lastFailedAt);
        outboxEvent1.setCreatedAt(createdTime);
        // 상태가 FAILED이면서 전체 시도 횟수가 4번째인 이벤트 (로직상 불가능한 상태의 이벤트 가정)
        OutboxEvent outboxEvent2 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 2}
        """);
        outboxEvent2.setAttemptCount(4);
        outboxEvent2.setStatus(OutboxEventStatus.FAILED);
        outboxEvent2.setLastFailedAt(lastFailedAt);
        outboxEvent2.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(outboxEvent1);
        outboxEventJpaRepository.save(outboxEvent2);

        // when
        sut.processPendingEvents(evaluationTime);

        em.flush();
        em.clear();

        // then
        OutboxEvent eventAtAttemptLimit = outboxEventJpaRepository.findById(outboxEvent1.getId()).get();
        OutboxEvent alreadyFailedEvent = outboxEventJpaRepository.findById(outboxEvent2.getId()).get();
        assertThat(eventAtAttemptLimit.getAttemptCount()).isEqualTo(6);
        assertThat(eventAtAttemptLimit.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(alreadyFailedEvent.getAttemptCount()).isEqualTo(4);
    }

    @Test
    void 한_이벤트의_실패가_다른_이벤트에_영향을_미치지_않는다() {
        // given
        Long orderId1 = 1L;
        Long orderId2 = 2L;
        LocalDateTime createdTime = LocalDateTime.of(2026, 11, 18, 20, 06);

        OutboxEvent event1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId1));
        event1.setStatus(OutboxEventStatus.PENDING);
        event1.setCreatedAt(createdTime);
        OutboxEvent event2 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId2));
        event2.setStatus(OutboxEventStatus.PENDING);
        event2.setCreatedAt(createdTime);
        outboxEventJpaRepository.saveAll(List.of(event1, event2));

        createShipment(orderId1);
        when(shipmentService.hasShipmentOf(orderId1)).thenReturn(false);

        // when
        sut.run();

        // then
        OutboxEvent duplicateShipmentEvent = outboxEventJpaRepository.findById(event1.getId()).get();
        OutboxEvent validEvent = outboxEventJpaRepository.findById(event2.getId()).get();
        assertThat(duplicateShipmentEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(validEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(validEvent.getProcessedAt()).isNotNull();
    }

}
