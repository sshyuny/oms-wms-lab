package com.sshyuny.omswms.shipment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;
import com.sshyuny.omswms.common.OutboxEventType;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentScheduler {

    private final OutboxEventJpaRepository outboxEventJpaRepository;
    private final ShipmentEventProcessor shipmentEventProcessor;
    private final Clock clock;

    @Scheduled(fixedRate = 10000)
    public void run() {

        LocalDateTime evaluationTime = LocalDateTime.now(clock);
        processPendingEvents(evaluationTime);
    }

    void processPendingEvents(LocalDateTime evaluationTime) {

        List<OutboxEvent> shipmentCreationEvents = outboxEventJpaRepository.findByEventTypeAndStatus(
            OutboxEventType.SHIPMENT_CREATION_REQUESTED, OutboxEventStatus.PENDING);
        
        for (OutboxEvent event : shipmentCreationEvents) {

            try {
                shipmentEventProcessor.createShipmentFromEvent(event.getId(), evaluationTime);
            } catch (Exception e) {
                log.error("출고 생성 이벤트 처리 도중 오류 발생: eventId={}", event.getId(), e);
            }
        }
    }

}
