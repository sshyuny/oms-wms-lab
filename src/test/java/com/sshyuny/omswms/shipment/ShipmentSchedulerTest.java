package com.sshyuny.omswms.shipment;

import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createShipmentEvent;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;
import com.sshyuny.omswms.IntegrationTest;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerTest extends IntegrationTest {

    @Autowired
    ShipmentScheduler sut;
    @Autowired
    EntityManager em;
    @Autowired 
    OutboxEventJpaRepository outboxEventJpaRepository;
    @Autowired
    ShipmentJpaRepository shipmentJpaRepository;

    @Transactional
    @Test
    void PENDING_상태의_출고_생성_요청만_처리한다() {
        // given
        OutboxEvent pendingRequest = createShipmentEvent(1L);
        OutboxEvent processedRequest = createShipmentEvent(2L);
        processedRequest.setStatus(OutboxEventStatus.PROCESSED);
        LocalDateTime originalProcessedAt = LocalDateTime.of(2026, 11, 14, 13, 44);
        processedRequest.setProcessedAt(originalProcessedAt);
        OutboxEvent unrelatedEvent = createShipmentEvent(3L);
        unrelatedEvent.setEventType("TEST");

        outboxEventJpaRepository.save(pendingRequest);
        outboxEventJpaRepository.save(processedRequest);
        outboxEventJpaRepository.save(unrelatedEvent);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent newlyProcessedEvent = outboxEventJpaRepository.findById(pendingRequest.getId()).get();
        OutboxEvent previouslyProcessedEvent = outboxEventJpaRepository.findById(processedRequest.getId()).get();
        OutboxEvent otherTypeEvent = outboxEventJpaRepository.findById(unrelatedEvent.getId()).get();

        assertThat(newlyProcessedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(newlyProcessedEvent.getProcessedAt()).isNotNull();
        assertThat(previouslyProcessedEvent.getProcessedAt()).isEqualTo(originalProcessedAt);
        assertThat(otherTypeEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(otherTypeEvent.getProcessedAt()).isNull();

        Shipment createdShipment = shipmentJpaRepository.findByOrderId(1L).get();
        boolean noShipmentForProcessedRequest = shipmentJpaRepository.findByOrderId(2L).isEmpty();
        boolean noShipmentForUnrelatedEvent = shipmentJpaRepository.findByOrderId(3L).isEmpty();

        assertThat(createdShipment.getStatus()).isEqualTo(ShipmentStatus.READY);
        assertThat(noShipmentForProcessedRequest).isTrue();
        assertThat(noShipmentForUnrelatedEvent).isTrue();
    }

}
