package com.sshyuny.omswms.common;

import java.time.Duration;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Getter;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "json")
    private String payload;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private OutboxEventStatus status;

    @Column(nullable = false)
    private Integer attemptCount = 0;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column
    private LocalDateTime processedAt;

    @Column
    private LocalDateTime lastFailedAt;

    public OutboxEvent(String eventType, String payload) {
        this.eventType = eventType;
        this.payload = payload;
        this.status = OutboxEventStatus.PENDING;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isWaitingRetry(LocalDateTime evaluationTime, Duration retryInterval) {
        return lastFailedAt != null && lastFailedAt.isAfter(evaluationTime.minus(retryInterval));
    }

    public boolean isPending() {
        return status == OutboxEventStatus.PENDING;
    }

    public boolean hasReachedLimit(int maxAttempts) {
        return attemptCount >= maxAttempts;
    }

    public void increaseAttempt() {
        attemptCount++;
    }

    public void markProcessed(LocalDateTime processedAt) {
        this.status = OutboxEventStatus.PROCESSED;
        this.processedAt = processedAt;
    }

    public void markAlreadyProcessed(LocalDateTime processedAt) {
        this.status = OutboxEventStatus.ALREADY_PROCESSED;
        this.processedAt = processedAt;
    }

    public void markFailed() {
        this.status = OutboxEventStatus.FAILED;
    }

    public void recordFailure(LocalDateTime failedAt, int maxAttempts) {
        if (hasReachedLimit(maxAttempts)) {
            markFailed();
        }
        this.lastFailedAt = failedAt;
    }

}
