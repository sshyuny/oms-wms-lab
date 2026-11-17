ALTER TABLE outbox_event
    ADD COLUMN attempt_count INT NOT NULL DEFAULT 0,
    ADD COLUMN last_failed_at DATETIME(6) NULL;
