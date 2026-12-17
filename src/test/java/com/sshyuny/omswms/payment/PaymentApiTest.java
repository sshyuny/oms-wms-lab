package com.sshyuny.omswms.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.sshyuny.omswms.IntegrationTest;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventType;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;
import com.sshyuny.omswms.order.OrderRepository;
import com.sshyuny.omswms.order.OrderStatus;
import com.sshyuny.omswms.shipment.ShipmentJpaRepository;
import com.sshyuny.omswms.shipment.ShipmentScheduler;
import com.sshyuny.omswms.shipment.ShipmentStatus;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

class PaymentApiTest extends IntegrationTest {

    @Autowired
    private FakePgClient fakePgClient;
    @Autowired
    private ShipmentScheduler shipmentScheduler;
    @Autowired
    private ShipmentJpaRepository shipmentJpaRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private OutboxEventJpaRepository outboxEventJpaRepository;

    @Test
    void 결제하면_주문이_결제완료되고_출고지시가_생성된다() throws Exception {
        // given
        Long productId = createProduct("SKU-001", 10_000L);
        setStock(productId, 10);
        Long orderId = createOrder(productId, 2);

        // when
        // 1. 결제 시도
        String response = postJson("/api/orders/" + orderId + "/payment", "", status().isCreated());
        // 2. 출고 생성 릴레이 실행
        shipmentScheduler.run();

        // then
        DocumentContext payment = JsonPath.parse(response);
        assertThat(payment.read("$.orderId", Long.class)).isEqualTo(orderId);
        assertThat(payment.read("$.amount", Long.class)).isEqualTo(23_000L);
        assertThat(payment.read("$.status", String.class)).isEqualTo("APPROVED");

        String pgTransactionId = payment.read("$.pgTransactionId", String.class);
        assertThat(fakePgClient.findTransaction(pgTransactionId))
                .hasValueSatisfying(transaction -> {
                    assertThat(transaction.amount()).isEqualTo(23_000L);
                    assertThat(transaction.status()).isEqualTo(PgTransactionStatus.APPROVED);
                });

        assertThat(orderRepository.findById(orderId))
            .hasValueSatisfying(order -> {
                assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
                assertThat(order.getPaidAt()).isNotNull();
            });

        assertThat(shipmentJpaRepository.findByOrderId(orderId))
            .hasValueSatisfying(shipment -> {
                assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY); // 출고에 이상이 없는지 확인
                assertThat(shipment.getOrderId()).isEqualTo(orderId);
            });
    }

    @Test
    void 창고가_중지돼있어도_결제가_완료된다() throws Exception {
        // given
        Long productId = createProduct("SKU-001", 10_000L);
        setStock(productId, 10);
        Long orderId = createOrder(productId, 2);

        mockMvc.perform(patch("/api/warehouses/{id}/status", 1L)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"status": "SUSPENDED"}
                        """))
                .andExpect(status().isOk());

        // when
        // 1. 결제 시도
        String response = postJson("/api/orders/" + orderId + "/payment", "", status().isCreated());
        // 2. 출고 생성 릴레이 실행
        shipmentScheduler.run();

        // then
        DocumentContext payment = JsonPath.parse(response);
        assertThat(payment.read("$.orderId", Long.class)).isEqualTo(orderId);
        assertThat(payment.read("$.amount", Long.class)).isEqualTo(23_000L);
        assertThat(payment.read("$.status", String.class)).isEqualTo("APPROVED");

        String pgTransactionId = payment.read("$.pgTransactionId", String.class);
        assertThat(fakePgClient.findTransaction(pgTransactionId))
                .hasValueSatisfying(transaction -> {
                    assertThat(transaction.amount()).isEqualTo(23_000L);
                    assertThat(transaction.status()).isEqualTo(PgTransactionStatus.APPROVED);
                });

        assertThat(orderRepository.findById(orderId))
            .hasValueSatisfying(order -> {
                assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
                assertThat(order.getPaidAt()).isNotNull();
            });

        assertThat(shipmentJpaRepository.findByOrderId(orderId)).isEmpty();

        List<OutboxEvent> events = outboxEventJpaRepository.findByEventTypeAndStatus(
            OutboxEventType.SHIPMENT_CREATION_REQUESTED, OutboxEventStatus.PENDING);
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getAttemptCount()).isEqualTo(1);
            assertThat(event.getLastFailedAt()).isNotNull();
        });
    }
}
