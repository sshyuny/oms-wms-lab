package com.sshyuny.omswms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.IntegrationTest;
import com.sshyuny.omswms.common.BusinessException;
import com.sshyuny.omswms.common.ErrorCode;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;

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
    @MockitoBean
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
        sut.createShipment();

        em.flush();
        em.clear();

        // then
        OutboxEvent oe1 = outboxEventJpaRepository.findById(outboxEvent1.getId()).get();
        assertThat(oe1.getLastFailedAt()).isNotNull();
        assertThat(oe1.getAttemptCount()).isEqualTo(1);
    }

    @Test
    @Transactional
    void 실패로부터_적정시점이_지나야_재시도를_한다() {
        // given
        // LocalDateTime givenTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime givenTime = LocalDateTime.now();
        LocalDateTime createdTime = givenTime.minusHours(1);

        // 10분 전 실패
        OutboxEvent outboxEvent1 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 1}
        """);
        outboxEvent1.setAttemptCount(1);
        outboxEvent1.setLastFailedAt(givenTime.minusSeconds(10*60+1));
        outboxEvent1.setCreatedAt(createdTime);
        // 9분 전 실패
        OutboxEvent outboxEvent2 = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": 2}
        """);
        outboxEvent2.setAttemptCount(1);
        outboxEvent2.setLastFailedAt(givenTime.minusSeconds(1*60));
        outboxEvent2.setCreatedAt(createdTime);

        outboxEventJpaRepository.save(outboxEvent1);
        outboxEventJpaRepository.save(outboxEvent2);

        // when
        sut.createShipment();

        em.flush();
        em.clear();

        // then
        assertThat(outboxEvent1.getAttemptCount()).isEqualTo(2);
        assertThat(outboxEvent2.getAttemptCount()).isEqualTo(1);
    }
}
