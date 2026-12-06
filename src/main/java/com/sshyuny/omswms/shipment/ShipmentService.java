package com.sshyuny.omswms.shipment;

import com.sshyuny.omswms.common.BusinessException;
import com.sshyuny.omswms.common.ErrorCode;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;
import com.sshyuny.omswms.order.Order;
import com.sshyuny.omswms.order.OrderRepository;
import com.sshyuny.omswms.order.OrderStatus;
import com.sshyuny.omswms.shipment.ShipmentScheduler.ShipmentCreation;
import com.sshyuny.omswms.warehouse.Warehouse;
import com.sshyuny.omswms.warehouse.WarehouseRepository;
import com.sshyuny.omswms.warehouse.WarehouseStatus;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j 
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ShipmentService {

    private final ShipmentJpaRepository shipmentJpaRepository;
    private final WarehouseRepository warehouseRepository;
    private final OrderRepository orderRepository;
    private final OutboxEventJpaRepository outboxEventJpaRepository;

    private final ObjectMapper mapper;

    @Value("${app.default-warehouse-id}")
    private Long defaultWarehouseId;
    private static final int MAX_ATTEMPTS = 6;

    @Transactional
    public void createShipmentFromEvent(Long eventId, LocalDateTime evaluationTime) {

        OutboxEvent event = outboxEventJpaRepository.findById(eventId).orElseThrow();
        LocalDateTime lastFailedAt = event.getLastFailedAt();

        if (lastFailedAt != null && lastFailedAt.isAfter(evaluationTime.minusMinutes(10)))
            return;
        if (event.getAttemptCount() >= MAX_ATTEMPTS) {
            event.setStatus(OutboxEventStatus.FAILED);
            outboxEventJpaRepository.save(event);
            return;
        }
        if (!event.getStatus().equals(OutboxEventStatus.PENDING))
            return;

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
            return;
        }

        // 이미 출고 생성이 되어있을 경우
        if (hasShipmentOf(orderId)) {
            event.setStatus(OutboxEventStatus.ALREADY_PROCESSED);
            event.setProcessedAt(LocalDateTime.now());
            // outboxEventJpaRepository.save(event);
            // log.warn("출고 생성 이벤트 - 이미 출고가 생성되어있음: eventId={}, orderId={}", event.getId(), orderId);
            return;
        }

        try {
            createShipment(orderId);
        } catch (Exception e) {
            if (event.getAttemptCount() >= MAX_ATTEMPTS) {
                event.setStatus(OutboxEventStatus.FAILED);
            }
            event.setLastFailedAt(LocalDateTime.now());
            outboxEventJpaRepository.save(event);
            log.error("출고 생성 이벤트 처리 실패: eventId={}, orderId={}", event.getId(), orderId, e);
            return;
        }

        event.setStatus(OutboxEventStatus.PROCESSED);
        event.setProcessedAt(LocalDateTime.now());
        outboxEventJpaRepository.save(event);
    }

    @Transactional
    public void createShipment(Long orderId) {
        Warehouse warehouse = warehouseRepository.findById(defaultWarehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.WAREHOUSE_NOT_FOUND));
        if (warehouse.getStatus() == WarehouseStatus.SUSPENDED) {
            throw new BusinessException(ErrorCode.WAREHOUSE_SUSPENDED);
        }
        shipmentJpaRepository.save(new Shipment(orderId, warehouse.getId()));
    }

    public ShipmentResponse getShipment(Long id) {
        return ShipmentResponse.from(getShipmentEntity(id));
    }

    public ShipmentResponse getShipmentByOrderId(Long orderId) {
        Shipment shipment = shipmentJpaRepository.findByOrderId(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SHIPMENT_NOT_FOUND));
        return ShipmentResponse.from(shipment);
    }

    public Boolean hasShipmentOf(Long orderId) {
        return shipmentJpaRepository.findByOrderId(orderId).isPresent();
    }

    @Transactional
    public ShipmentResponse startPicking(Long id) {
        Shipment shipment = getShipmentEntity(id);
        changeStatus(shipment, ShipmentStatus.READY, ShipmentStatus.PICKING);
        return ShipmentResponse.from(shipment);
    }

    @Transactional
    public ShipmentResponse pack(Long id) {
        Shipment shipment = getShipmentEntity(id);
        changeStatus(shipment, ShipmentStatus.PICKING, ShipmentStatus.PACKED);
        return ShipmentResponse.from(shipment);
    }

    @Transactional
    public ShipmentResponse ship(Long id) {
        Shipment shipment = getShipmentEntity(id);
        changeStatus(shipment, ShipmentStatus.PACKED, ShipmentStatus.SHIPPED);
        shipment.setShippedAt(LocalDateTime.now());

        Order order = orderRepository.findById(shipment.getOrderId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
        order.setStatus(OrderStatus.SHIPPED);

        return ShipmentResponse.from(shipment);
    }

    private void changeStatus(Shipment shipment, ShipmentStatus expected, ShipmentStatus next) {
        if (shipment.getStatus() != expected) {
            throw new BusinessException(ErrorCode.INVALID_SHIPMENT_STATUS);
        }
        shipment.setStatus(next);
    }

    private Shipment getShipmentEntity(Long id) {
        return shipmentJpaRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.SHIPMENT_NOT_FOUND));
    }
}
