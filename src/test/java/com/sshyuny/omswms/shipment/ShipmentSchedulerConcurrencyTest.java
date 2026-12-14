package com.sshyuny.omswms.shipment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.sshyuny.omswms.IntegrationTest;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;
import com.sshyuny.omswms.common.OutboxEventStatus;

public class ShipmentSchedulerConcurrencyTest extends IntegrationTest {

    @Autowired
    ShipmentScheduler sut;
    @Autowired
    OutboxEventJpaRepository outboxEventJpaRepository;
    @Autowired
    ShipmentJpaRepository shipmentJpaRepository;

    @Test 
    void 동시에_같은_이벤트를_처리해도_출고는_하나만_생성된다() throws InterruptedException, ExecutionException {
        // given
        Long orderId = 1L;
        int attemptCount = 0;
        LocalDateTime createdTime = LocalDateTime.of(2026, 11, 18, 20, 06);

        OutboxEvent event = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId));
        event.setStatus(OutboxEventStatus.PENDING);
        event.setAttemptCount(attemptCount);
        event.setCreatedAt(createdTime);
        event.setProcessedAt(null);
        outboxEventJpaRepository.save(event);

        // when
        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threadCount; i++) {
                // 예외가 발생하면 테스트가 실패하는게 정책이므로 future에서 예외를 잡지 않는다.
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();

                    sut.run();

                    return null;
                }));
            }

            ready.await();
            start.countDown();

            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        // then
        OutboxEvent savedEvent = outboxEventJpaRepository.findById(event.getId()).get();
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(savedEvent.getAttemptCount()).isEqualTo(1);

        Long shipmentCount = countShipmentOf(orderId);
        assertThat(shipmentCount).isEqualTo(1L); // 하나의 출고만 생성됐는지 확인

        Shipment shipment = shipmentJpaRepository.findByOrderId(orderId).get();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY); // 출고에 이상이 없는지 확인
    }

    @Test
    void 성공한_이벤트는_변경_없이_지나간다() throws InterruptedException, ExecutionException {
        // given
        Long orderId = 1L;
        int attemptCount = 5;
        LocalDateTime createdTime = LocalDateTime.of(2026, 11, 18, 20, 06);
        LocalDateTime lastFailedAt = LocalDateTime.of(2026, 11, 18, 20, 8);

        OutboxEvent event = new OutboxEvent("SHIPMENT_CREATION_REQUESTED", """
            {"orderId": %d}
        """.formatted(orderId));
        event.setStatus(OutboxEventStatus.PENDING);
        event.setAttemptCount(attemptCount);
        event.setCreatedAt(createdTime);
        event.setProcessedAt(null);
        event.setLastFailedAt(lastFailedAt);
        outboxEventJpaRepository.save(event);

        // when
        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threadCount; i++) {
                // 예외가 발생하면 테스트가 실패하는게 정책이므로 future에서 예외를 잡지 않는다.
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();

                    sut.run();

                    return null;
                }));
            }

            ready.await();
            start.countDown();

            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        // then
        OutboxEvent savedEvent = outboxEventJpaRepository.findById(event.getId()).get();
        assertThat(savedEvent.getStatus()).isEqualTo(OutboxEventStatus.PROCESSED);
        assertThat(savedEvent.getAttemptCount()).isEqualTo(attemptCount + 1);
        assertThat(savedEvent.getLastFailedAt()).isEqualTo(lastFailedAt);

        Long shipmentCount = countShipmentOf(orderId);
        assertThat(shipmentCount).isEqualTo(1L); // 하나의 출고만 생성됐는지 확인

        Shipment shipment = shipmentJpaRepository.findByOrderId(orderId).get();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY); // 출고에 이상이 없는지 확인
    }

}
