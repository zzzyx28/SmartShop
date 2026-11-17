CREATE TABLE waitlist (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 activity_id BIGINT NOT NULL,
 ticket_tier_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'WAITING',
 registration_id BIGINT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
 active_guard TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'WAITING' THEN 1 ELSE NULL END) STORED,
 UNIQUE KEY uk_waitlist_active (user_id, activity_id, active_guard),
 INDEX idx_waitlist_queue (ticket_tier_id, status, id),
 FOREIGN KEY (activity_id) REFERENCES activity(id),
 FOREIGN KEY (ticket_tier_id) REFERENCES ticket_tier(id),
 FOREIGN KEY (registration_id) REFERENCES registration(id)
) ENGINE=InnoDB;
