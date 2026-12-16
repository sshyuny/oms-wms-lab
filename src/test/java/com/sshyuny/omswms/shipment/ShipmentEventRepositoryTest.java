package com.sshyuny.omswms.shipment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventStatus;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ShipmentEventRepositoryTest extends ShipmentSchedulerTestSupport {

    @Autowired
    ShipmentEventRepository sut;
    @Autowired
    ObjectMapper mapper;

    @Test
    void 출고_생성_요청을_주문_ID_숫자_payload로_기록한다() {
        sut.publishShipmentCreation(1L);

        OutboxEvent event = outboxEventJpaRepository.findAll().getFirst();
        JsonNode payload = mapper.readTree(event.getPayload());

        assertThat(event.getEventType()).isEqualTo("SHIPMENT_CREATION_REQUESTED");
        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(payload).isEqualTo(mapper.readTree("""
            {"orderId": 1}
        """));
        assertThat(payload.get("orderId").isIntegralNumber()).isTrue();
    }

    @Test
    void 기록한_payload에서_주문_ID를_읽는다() {
        sut.publishShipmentCreation(1L);

        OutboxEvent event = outboxEventJpaRepository.findAll().getFirst();

        assertThat(sut.readOrderId(event.getPayload())).isEqualTo(1L);
    }
}
