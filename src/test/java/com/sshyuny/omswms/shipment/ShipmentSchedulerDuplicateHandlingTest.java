package com.sshyuny.omswms.shipment;

import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createShipmentEvent;
import static org.assertj.core.api.Assertions.assertThat;
import java.time.Clock;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventStatus;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerDuplicateHandlingTest extends ShipmentSchedulerTestSupport {
    
    @Autowired
    ShipmentScheduler sut;
    @Autowired
    ShipmentJpaRepository shipmentJpaRepository;
    @Autowired
    EntityManager em;
    @MockitoBean
    Clock clock;

    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 18, 20, 7);

    @BeforeEach
    void setUp() {
        fixClock(clock, NOW);
    }

    @Test
    @Transactional
    void 이미_출고가_있으면_PENDING_이벤트를_ALREADY_PROCESSED로_변경한다() throws Exception {
        // given
        Long orderId = 1L;
        createShipment(orderId);

        OutboxEvent pendingEvent = createShipmentEvent(orderId);
        pendingEvent.setAttemptCount(1);
        outboxEventJpaRepository.save(pendingEvent);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(pendingEvent.getId());
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.ALREADY_PROCESSED);
        assertThat(savedEvent.getAttemptCount()).isEqualTo(2);
        assertThat(savedEvent.getProcessedAt()).isEqualTo(NOW);

        Shipment shipment = shipmentJpaRepository.findByOrderId(orderId).get();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY);
    }

    @Test
    @Transactional
    void 이벤트_상태가_ALREADY_PROCESSED면_처리하지_않는다() {
        // given
        Long orderId = 1L;
        int attemptCount = 2;
        LocalDateTime processedTime = LocalDateTime.of(2026, 11, 18, 20, 06);

        OutboxEvent alreadyProcessed = createShipmentEvent(orderId);
        alreadyProcessed.setStatus(OutboxEventStatus.ALREADY_PROCESSED);
        alreadyProcessed.setAttemptCount(attemptCount);
        alreadyProcessed.setProcessedAt(processedTime);
        outboxEventJpaRepository.save(alreadyProcessed);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(alreadyProcessed.getId());
        assertThat(savedEvent.getAttemptCount()).isEqualTo(attemptCount);
        assertThat(savedEvent.getProcessedAt()).isEqualTo(processedTime);
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.ALREADY_PROCESSED);
    }

}
