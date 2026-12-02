package com.sshyuny.omswms.shipment;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentScheduler {

    private final OutboxEventJpaRepository outboxEventJpaRepository;
    private final ShipmentService shipmentService;

    private final ObjectMapper mapper;

    @Scheduled(fixedRate = 10000)
    public void run() {

        LocalDateTime evaluationTime = LocalDateTime.now();
        processPendingEvents(evaluationTime);
    }

    void processPendingEvents(LocalDateTime evaluationTime) {
        List<OutboxEvent> shipmentCreationEvents = outboxEventJpaRepository.findByEventTypeAndStatus(
            "SHIPMENT_CREATION_REQUESTED", "PENDING");
        
        for (OutboxEvent event : shipmentCreationEvents) {
            LocalDateTime lastFailedAt = event.getLastFailedAt();
            if (lastFailedAt != null && lastFailedAt.isAfter(evaluationTime.minusMinutes(10)))
                continue;

            String payload = event.getPayload();
            ShipmentCreation shipmentCreation = mapper.readValue(payload, ShipmentCreation.class);
            Long orderId = Long.valueOf(shipmentCreation.orderId());

            event.setAttemptCount(event.getAttemptCount() + 1);

            try {
                shipmentService.createShipment(orderId);
                event.setStatus("PROCESSED");
                event.setProcessedAt(LocalDateTime.now());
                outboxEventJpaRepository.save(event);
            } catch (Exception e) {
                if (event.getAttemptCount() >= 6) {
                    event.setStatus("FAILED");
                }
                event.setLastFailedAt(LocalDateTime.now());
                outboxEventJpaRepository.save(event);
                log.error("출고 생성 이벤트 처리 실패: eventId={}, orderId={}", event.getId(), orderId, e);
            }
        }
    }

    record ShipmentCreation(String orderId) {}
    
}
