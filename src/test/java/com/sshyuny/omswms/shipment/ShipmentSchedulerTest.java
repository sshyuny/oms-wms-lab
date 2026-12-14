package com.sshyuny.omswms.shipment;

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
    void PENDING_상태의_출고_생성_이벤트를_처리한다() {
        // given
        OutboxEvent outboxEvent1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
        OutboxEvent outboxEvent2 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 2}
        """);
        outboxEvent2.setStatus(OutboxEventStatus.PROCESSED);
        LocalDateTime givenTime = LocalDateTime.of(2026, 11, 14, 13, 44);
        outboxEvent2.setProcessedAt(givenTime);
        OutboxEvent outboxEvent3 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 3}
        """);
        outboxEvent3.setEventType("TEST");

        outboxEventJpaRepository.save(outboxEvent1);
        outboxEventJpaRepository.save(outboxEvent2);
        outboxEventJpaRepository.save(outboxEvent3);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent newlyProcessedEvent = outboxEventJpaRepository.findById(outboxEvent1.getId()).get();
        OutboxEvent previouslyProcessedEvent = outboxEventJpaRepository.findById(outboxEvent2.getId()).get();
        OutboxEvent otherTypeEvent = outboxEventJpaRepository.findById(outboxEvent3.getId()).get();

        assertThat(newlyProcessedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(newlyProcessedEvent.getProcessedAt()).isNotNull();
        assertThat(previouslyProcessedEvent.getProcessedAt()).isEqualTo(givenTime);
        assertThat(otherTypeEvent.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(otherTypeEvent.getProcessedAt()).isNull();

        Shipment shipment1 = shipmentJpaRepository.findByOrderId(1L).get();
        boolean isShipment2Empty = shipmentJpaRepository.findByOrderId(2L).isEmpty();
        boolean isShipment3Empty = shipmentJpaRepository.findByOrderId(3L).isEmpty();

        assertThat(shipment1.getStatus()).isEqualTo(ShipmentStatus.READY);
        assertThat(isShipment2Empty).isTrue();
        assertThat(isShipment3Empty).isTrue();
    }

}
