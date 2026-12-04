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
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentScheduler {

    private final OutboxEventJpaRepository outboxEventJpaRepository;
    private final ShipmentService shipmentService;

    private final ObjectMapper mapper;

    private static final int MAX_ATTEMPTS = 6;

    @Scheduled(fixedRate = 10000)
    public void run() {

        LocalDateTime evaluationTime = LocalDateTime.now();
        processPendingEvents(evaluationTime);
    }

    void processPendingEvents(LocalDateTime evaluationTime) {
        List<OutboxEvent> shipmentCreationEvents = outboxEventJpaRepository.findByEventTypeAndStatus(
            "SHIPMENT_CREATION_REQUESTED", OutboxEventStatus.PENDING);
        
        for (OutboxEvent event : shipmentCreationEvents) {
            LocalDateTime lastFailedAt = event.getLastFailedAt();

            if (lastFailedAt != null && lastFailedAt.isAfter(evaluationTime.minusMinutes(10)))
                continue;
            if (event.getAttemptCount() >= MAX_ATTEMPTS) {
                event.setStatus(OutboxEventStatus.FAILED);
                outboxEventJpaRepository.save(event);
                continue;
            }

            // 이번 시도 횟수 반영
            event.setAttemptCount(event.getAttemptCount() + 1);

            String payload = event.getPayload();
            Long orderId;
            try {
                ShipmentCreation shipmentCreation = mapper.readValue(payload, ShipmentCreation.class);
                orderId = Long.valueOf(shipmentCreation.orderId());
            } catch (Exception e) {
                if (event.getAttemptCount() >= MAX_ATTEMPTS) {
                    event.setStatus(OutboxEventStatus.FAILED);
                }
                event.setLastFailedAt(LocalDateTime.now());
                outboxEventJpaRepository.save(event);
                log.error("출고 생성 이벤트 페이로드 JSON 파싱 중 실패: eventId={}", event.getId(), e);
                continue;
            }

            // 이미 출고 생성이 되어있을 경우
            if (shipmentService.hasShipmentOf(orderId)) {
                event.setStatus(OutboxEventStatus.ALREADY_PROCESSED);
                event.setProcessedAt(LocalDateTime.now());
                continue;
            }

            try {
                shipmentService.createShipment(orderId);
            } catch (Exception e) {
                if (event.getAttemptCount() >= MAX_ATTEMPTS) {
                    event.setStatus(OutboxEventStatus.FAILED);
                }
                event.setLastFailedAt(LocalDateTime.now());
                outboxEventJpaRepository.save(event);
                log.error("출고 생성 이벤트 처리 실패: eventId={}, orderId={}", event.getId(), orderId, e);
                continue;
            }

            event.setStatus(OutboxEventStatus.PROCESSED);
            event.setProcessedAt(LocalDateTime.now());
            outboxEventJpaRepository.save(event);
        }
    }

    record ShipmentCreation(String orderId) {}
    
}
