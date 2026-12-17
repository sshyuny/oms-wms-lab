package com.sshyuny.omswms.shipment;

import org.springframework.beans.factory.annotation.Autowired;

import com.sshyuny.omswms.IntegrationTest;
import com.sshyuny.omswms.common.OutboxEvent;
import com.sshyuny.omswms.common.OutboxEventJpaRepository;

abstract class ShipmentSchedulerTestSupport extends IntegrationTest {

    @Autowired
    OutboxEventJpaRepository outboxEventJpaRepository;

    OutboxEvent findEvent(Long eventId) {
        return outboxEventJpaRepository.findById(eventId).orElseThrow();
    }
}
