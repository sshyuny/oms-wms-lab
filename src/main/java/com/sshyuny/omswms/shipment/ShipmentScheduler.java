package com.sshyuny.omswms.shipment;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentScheduler {

    private final OutboxEventJpaRepository outboxEventJpaRepository;
    private final ShipmentService shipmentService;

    @Scheduled(fixedRate = 10000)
    public void run() {

        LocalDateTime evaluationTime = LocalDateTime.now();
        processPendingEvents(evaluationTime);
    }

    void processPendingEvents(LocalDateTime evaluationTime) {

        List<OutboxEvent> shipmentCreationEvents = outboxEventJpaRepository.findByEventTypeAndStatus(
            "SHIPMENT_CREATION_REQUESTED", OutboxEventStatus.PENDING);
        
        for (OutboxEvent event : shipmentCreationEvents) {

            shipmentService.createShipmentFromEvent(event.getId(), evaluationTime);
        }
    }

    record ShipmentCreation(String orderId) {}
    
}
