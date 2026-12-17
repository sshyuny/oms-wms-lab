package com.sshyuny.omswms.shipment;

import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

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

    static void fixClock(Clock clock, LocalDateTime now) {
        ZoneId zone = ZoneId.systemDefault();
        given(clock.getZone()).willReturn(zone);
        given(clock.instant()).willReturn(now.atZone(zone).toInstant());
    }
}
