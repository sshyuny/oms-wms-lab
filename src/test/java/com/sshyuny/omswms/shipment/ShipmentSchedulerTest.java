package com.sshyuny.omswms.shipment;

import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createShipmentEvent;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventStatus;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerTest extends ShipmentSchedulerTestSupport {

    @Autowired
    ShipmentScheduler sut;
    @Autowired
    EntityManager em;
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
        OutboxEvent newlyProcessedEvent = findEvent(pendingRequest.getId());
        OutboxEvent previouslyProcessedEvent = findEvent(processedRequest.getId());
        OutboxEvent otherTypeEvent = findEvent(unrelatedEvent.getId());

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

    @Transactional
    @Test
    void 주문_ID가_숫자_문자열이어도_출고를_생성한다() {
        // given
        OutboxEvent event = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": "12"}
        """);
        outboxEventJpaRepository.save(event);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(event.getId());
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(shipmentJpaRepository.findByOrderId(12L)).isPresent();
    }

}
