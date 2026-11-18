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

}
