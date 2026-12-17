package com.sshyuny.omswms.shipment;

import static com.sshyuny.omswms.shipment.ShipmentEventFixture.createShipmentEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventType;
import com.sshyuny.omswms.common.OutboxEventStatus;

import jakarta.persistence.EntityManager;

public class ShipmentSchedulerTest extends ShipmentSchedulerTestSupport {

    @Autowired
    ShipmentScheduler sut;
    @Autowired
    EntityManager em;
    @Autowired
    ShipmentJpaRepository shipmentJpaRepository;
    @Autowired
    ShipmentEventProcessor shipmentEventProcessor;
    @MockitoBean
    Clock clock;

    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 18, 20, 7);

    @BeforeEach
    void setUp() {
        fixClock(clock, NOW);
    }

    @Transactional
    @Test
    void PENDING_상태의_출고_생성_요청만_처리한다() {
        // given
        OutboxEvent pendingRequest = createShipmentEvent(1L);
        OutboxEvent processedRequest = createShipmentEvent(2L);
        processedRequest.setStatus(OutboxEventStatus.PROCESSED);
        LocalDateTime originalProcessedAt = LocalDateTime.of(2026, 11, 14, 13, 44);
        processedRequest.setProcessedAt(originalProcessedAt);

        outboxEventJpaRepository.save(pendingRequest);
        outboxEventJpaRepository.save(processedRequest);
        // OutboxEventType에 없는 타입은 엔티티로 만들 수 없어 직접 저장한다
        jdbcTemplate.update("""
            insert into outbox_event (event_type, payload, status, created_at)
            values ('TEST', '{"orderId": 3}', 'PENDING', now(6))
            """);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent newlyProcessedEvent = findEvent(pendingRequest.getId());
        OutboxEvent previouslyProcessedEvent = findEvent(processedRequest.getId());
        // 엔티티로 읽으면 'TEST'를 OutboxEventType으로 바꾸다 매핑 예외가 나서 SQL로 조회한다
        Map<String, Object> otherTypeEvent = jdbcTemplate.queryForMap(
            "select status, processed_at from outbox_event where event_type = 'TEST'");

        assertThat(newlyProcessedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(newlyProcessedEvent.getProcessedAt()).isEqualTo(NOW);
        assertThat(previouslyProcessedEvent.getProcessedAt()).isEqualTo(originalProcessedAt);
        assertThat(otherTypeEvent.get("status")).isEqualTo("PENDING");
        assertThat(otherTypeEvent.get("processed_at")).isNull();

        Shipment createdShipment = shipmentJpaRepository.findByOrderId(1L).get();
        boolean noShipmentForProcessedRequest = shipmentJpaRepository.findByOrderId(2L).isEmpty();
        boolean noShipmentForUnrelatedEvent = shipmentJpaRepository.findByOrderId(3L).isEmpty();

        assertThat(createdShipment.getStatus()).isEqualTo(ShipmentStatus.READY);
        assertThat(noShipmentForProcessedRequest).isTrue();
        assertThat(noShipmentForUnrelatedEvent).isTrue();
    }

    @Transactional
    @Test
    void 주문_ID가_숫자_문자열이어도_출고를_생성한다() {
        // given
        OutboxEvent event = new OutboxEvent(OutboxEventType.SHIPMENT_CREATION_REQUESTED, """
            {"orderId": "12"}
        """);
        outboxEventJpaRepository.save(event);

        // when
        sut.run();

        em.flush();
        em.clear();

        // then
        OutboxEvent savedEvent = findEvent(event.getId());
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(shipmentJpaRepository.findByOrderId(12L)).isPresent();
    }

    @Test
    void 이벤트가_없으면_이벤트_ID를_담은_예외를_던진다() {
        assertThatThrownBy(() -> shipmentEventProcessor.createShipmentFromEvent(-1L, LocalDateTime.now()))
            .isInstanceOf(NoSuchElementException.class)
            .hasMessageContaining("eventId=-1");
    }

}
