package com.sshyuny.omswms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.IntegrationTest;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerDuplicateHandlingTest extends IntegrationTest {
    
    @Autowired
    ShipmentScheduler sut;
    @Autowired
    ShipmentJpaRepository shipmentJpaRepository;
    @Autowired
    EntityManager em;
    @Autowired 
    OutboxEventJpaRepository outboxEventJpaRepository;

    @Test
    @Transactional
    void 이미_출고가_있지만_PENDING상태의_주문일때() throws Exception {
        // given
        Long orderId = 1L;
        createShipment(orderId);

        OutboxEvent alreadyProcessed = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId));
        alreadyProcessed.setStatus(OutboxEventStatus.PENDING);
        alreadyProcessed.setAttemptCount(1);
        alreadyProcessed.setProcessedAt(null);
        outboxEventJpaRepository.save(alreadyProcessed);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent oe1 = outboxEventJpaRepository.findById(alreadyProcessed.getId()).get();
        assertThat(oe1.getStatus()).isEqualTo(OutboxEventStatus.ALREADY_PROCESSED);
        assertThat(oe1.getAttemptCount()).isEqualTo(2);
        assertThat(oe1.getProcessedAt()).isNotNull();

        Shipment shipment = shipmentJpaRepository.findByOrderId(orderId).get(); // 하나의 출고만 생성됐는지 확인
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY); // 출고에 이상이 없는지 확인
    }

    @Test
    @Transactional
    void 이벤트_상태가_ALREADY_PROCESSED면_처리하지_않는다() {
        // given
        Long orderId = 1L;
        int attemptCount = 2;
        LocalDateTime processedTime = LocalDateTime.of(2026, 11, 18, 20, 06);

        OutboxEvent alreadyProcessed = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId));
        alreadyProcessed.setStatus(OutboxEventStatus.ALREADY_PROCESSED);
        alreadyProcessed.setAttemptCount(attemptCount);
        alreadyProcessed.setProcessedAt(processedTime);
        outboxEventJpaRepository.save(alreadyProcessed);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent oe1 = outboxEventJpaRepository.findById(alreadyProcessed.getId()).get();
        assertThat(oe1.getAttemptCount()).isEqualTo(attemptCount);
        assertThat(oe1.getProcessedAt()).isEqualTo(processedTime);
        assertThat(oe1.getStatus()).isEqualTo(OutboxEventStatus.ALREADY_PROCESSED);
    }

}
