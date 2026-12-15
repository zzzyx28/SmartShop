package com.backend.service;

import com.backend.contract.ActivityPhase;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/** Transaction locks, acquired in activity → ticket tier → participant order. */
@Component
public class TicketWriteLocks {
    private static final RowMapper<RegistrationWindow> WINDOW_ROW = (rs, row) -> new RegistrationWindow(
            rs.getInt("status"), rs.getObject("registration_start", LocalDateTime.class),
            rs.getObject("event_start", LocalDateTime.class));

    private final JdbcTemplate jdbc;

    public TicketWriteLocks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public RegistrationWindow shareActivity(Long id) {
        return jdbc.query("SELECT status,registration_start,event_start FROM activity WHERE id=? FOR SHARE",
                        WINDOW_ROW, id).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("活动不存在"));
    }

    public Optional<RegistrationWindow> tryShareOpenActivity(Long id) {
        return jdbc.query("SELECT status,registration_start,event_start FROM activity WHERE id=? FOR SHARE SKIP LOCKED",
                WINDOW_ROW, id).stream().findFirst().filter(RegistrationWindow::isOpen);
    }

    public record RegistrationWindow(int status, LocalDateTime startsAt, LocalDateTime endsAt) {
        private ActivityPhase phase() {
            return ActivityPhase.at(status, startsAt, endsAt, null, ActivityPhase.campusNow());
        }

        public boolean isOpen() {
            return phase() == ActivityPhase.OPEN;
        }

        public void requireOpen() {
            switch (phase()) {
                case OPEN -> { }
                case SCHEDULED -> throw new IllegalStateException("活动报名尚未开始");
                case STARTED -> throw new IllegalStateException("活动已开始，报名已截止");
                default -> throw new IllegalStateException("活动报名已关闭");
            }
        }
    }

    public void lockActivityForUpdate(Long id) {
        if (jdbc.queryForList("SELECT id FROM activity WHERE id=? FOR UPDATE", id).isEmpty()) {
            throw new IllegalStateException("活动不存在");
        }
    }

    public void lockParticipant(Long activityId, Long userId) {
        // The insert or duplicate-key update takes an exclusive lock on this user's row.
        jdbc.update("""
                INSERT INTO activity_participant_lock(activity_id,user_id) VALUES(?,?)
                ON DUPLICATE KEY UPDATE user_id=activity_participant_lock.user_id
                """, activityId, userId);
    }
}
