package com.sshyuny.omswms.shipment;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.NoSuchElementException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentEventProcessor {

    private final OutboxEventJpaRepository outboxEventJpaRepository;
    private final ShipmentEventRepository shipmentEventRepository;
    private final ShipmentService shipmentService;
    private final Clock clock;

    @Transactional
    public void createShipmentFromEvent(Long eventId, LocalDateTime evaluationTime) {

        OutboxEvent event = outboxEventJpaRepository.findByIdWithLock(eventId)
                .orElseThrow(() -> new NoSuchElementException("출고 생성 이벤트가 없음: eventId=" + eventId));

        if (event.isWaitingRetry(evaluationTime))
            return;
        if (!event.isPending())
            return;
        if (event.hasReachedLimit()) {
            event.markFailed();
            return;
        }

        event.increaseAttempt();

        Long orderId;
        try {
            orderId = shipmentEventRepository.readOrderId(event.getPayload());
            if (orderId == null) {
                throw new IllegalArgumentException("출고 생성 이벤트 payload에 주문 ID가 없음");
            }
        } catch (Exception e) {
            event.recordFailure(LocalDateTime.now(clock));
            log.error("출고 생성 이벤트 페이로드 JSON 파싱 중 실패: eventId={}", event.getId(), e);
            return;
        }

        if (shipmentService.hasShipmentOf(orderId)) {
            event.markAlreadyProcessed(LocalDateTime.now(clock));
            log.warn("출고 생성 이벤트 - 이미 출고가 생성되어있음: eventId={}, orderId={}", event.getId(), orderId);
            return;
        }

        try {
            shipmentService.createShipment(orderId);
        } catch (Exception e) {
            event.recordFailure(LocalDateTime.now(clock));
            log.error("출고 생성 이벤트 처리 실패: eventId={}, orderId={}", event.getId(), orderId, e);
            return;
        }

        event.markProcessed(LocalDateTime.now(clock));
    }
}
