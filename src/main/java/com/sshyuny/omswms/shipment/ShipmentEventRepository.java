package com.sshyuny.omswms.shipment;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventType;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class ShipmentEventRepository {

    private final OutboxEventJpaRepository outboxEventJpaRepository;

    private final ObjectMapper mapper;

    @Transactional
    public void publishShipmentCreation(Long orderId) {
        String payload = mapper.writeValueAsString(new ShipmentCreation(orderId));

        OutboxEvent createShipmentOutbox = new OutboxEvent(OutboxEventType.SHIPMENT_CREATION_REQUESTED, payload);
        outboxEventJpaRepository.save(createShipmentOutbox);
    }

    public Long readOrderId(String payload) {
        ShipmentCreation shipmentCreation = mapper.readerFor(ShipmentCreation.class)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .readValue(payload);
        return shipmentCreation.orderId();
    }

    private record ShipmentCreation(Long orderId) {}

}
