package com.backend.service;

import com.backend.contract.ActivityPhase;
import com.backend.contract.RegistrationNotification;
import com.backend.dao.mapper.RegistrationMapper;
import com.backend.dao.mapper.TicketTierMapper;
import com.backend.entity.Registration;
import com.backend.entity.TicketTier;
import com.backend.exception.UnauthorizedException;
import com.backend.messaging.OutboxStore;
import com.backend.util.AuthContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

/**
 * 票档内按入队 ID 排序。后台从数据库中的空余名额和有效候补恢复待处理的递补。
 */
@Slf4j
@Service
public class WaitlistService {

    static final String WAITING = "WAITING";
    static final String PROMOTED = "PROMOTED";
    static final String CANCELLED = "CANCELLED";
    static final String INVALID = "INVALID";

    private final JdbcTemplate jdbc;
    private final TicketWriteLocks locks;
    private final TicketTierMapper tiers;
    private final RegistrationMapper registrations;
    private final OutboxStore outbox;
    private final TransactionTemplate tx;
    private final int maxPromotionsPerTx;
    private final int reconcileBatch;
    private final boolean reconcileEnabled;
    private volatile long lastScannedTierId;

    public WaitlistService(JdbcTemplate jdbc,
                           TicketWriteLocks locks,
                           TicketTierMapper tiers,
                           RegistrationMapper registrations,
                           OutboxStore outbox,
                           PlatformTransactionManager transactionManager,
                           @Value("${app.waitlist.max-promotions-per-transaction:100}") int maxPromotionsPerTx,
                           @Value("${app.waitlist.reconcile-batch:100}") int reconcileBatch,
                           @Value("${app.waitlist.reconcile-enabled:true}") boolean reconcileEnabled) {
        this.jdbc = jdbc;
        this.locks = locks;
        this.tiers = tiers;
        this.registrations = registrations;
        this.outbox = outbox;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.maxPromotionsPerTx = Math.max(1, maxPromotionsPerTx);
        this.reconcileBatch = Math.max(1, reconcileBatch);
        this.reconcileEnabled = reconcileEnabled;
    }

    /** 入队结果；position 是查询时的近似排位，并发期间可能变化。 */
    public record JoinResult(Long id, String status, Long registrationId, Integer position) {
    }

    public boolean hasWaitingActivity(Long activityId) {
        return jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM waitlist WHERE activity_id=? AND status=?)",
                Boolean.class, activityId, WAITING);
    }

    public boolean hasWaitingUser(Long activityId, Long userId) {
        return jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM waitlist WHERE activity_id=? AND user_id=? AND active_guard=1)",
                Boolean.class, activityId, userId);
    }

    public boolean hasWaitingTier(Long tierId) {
        return jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM waitlist WHERE ticket_tier_id=? AND status=?)",
                Boolean.class, tierId, WAITING);
    }

    public JoinResult join(Long activityId, Long tierId) {
        Long userId = requireUser();
        Long id = tx.execute(status -> enqueue(activityId, tierId, userId));
        return describe(id);
    }

    private long enqueue(Long activityId, Long tierId, Long userId) {
        var window = locks.shareActivity(activityId);
        window.requireOpen();

        TicketTier tier = tiers.lockById(activityId, tierId);
        if (tier == null) {
            throw new IllegalArgumentException("票档不存在");
        }
        locks.lockParticipant(activityId, userId);

        if (registrations.hasActiveRegistration(activityId, userId)) {
            // 响应丢失后重试时，返回关联当前有效报名的候补记录。
            List<Long> promoted = jdbc.queryForList("""
                    SELECT w.id FROM registration r JOIN waitlist w ON w.registration_id=r.id
                    WHERE r.activity_id=? AND r.user_id=? AND r.active_guard=1 AND w.status=?
                    ORDER BY w.id DESC LIMIT 1
                    """, Long.class, activityId, userId, PROMOTED);
            if (!promoted.isEmpty()) {
                return promoted.getFirst();
            }
            throw new IllegalStateException("已有报名或候补");
        }

        List<Map<String, Object>> waiting = jdbc.queryForList(
                "SELECT id,ticket_tier_id FROM waitlist WHERE activity_id=? AND user_id=? AND active_guard=1",
                activityId, userId);
        if (!waiting.isEmpty()) {
            long existingTier = ((Number) waiting.getFirst().get("ticket_tier_id")).longValue();
            if (existingTier == tierId.longValue()) {
                // 同一票档重复提交按幂等处理，返回当前队内状态。
                return ((Number) waiting.getFirst().get("id")).longValue();
            }
            throw new IllegalStateException("您已在其他票档候补");
        }

        if (tier.getCapacity() != null && tier.getCapacity() > 0 && !hasWaitingTier(tierId)) {
            throw new IllegalStateException("当前有空余名额，请直接报名");
        }

        window.requireOpen();
        jdbc.update("INSERT INTO waitlist(activity_id,ticket_tier_id,user_id) VALUES(?,?,?)",
                activityId, tierId, userId);
        // 获取 ID 后再递补，同步模式可能会移除该用户的 WAITING 状态。
        long id = jdbc.queryForObject("""
                SELECT id FROM waitlist WHERE activity_id=? AND user_id=? AND active_guard=1
                """, Long.class, activityId, userId);
        if (!reconcileEnabled) {
            promote(tier, window);
        }
        return id;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void leave(Long id) {
        Long userId = requireUser();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT activity_id,ticket_tier_id FROM waitlist WHERE id=? AND user_id=?", id, userId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("候补不存在");
        }
        Long activityId = ((Number) rows.getFirst().get("activity_id")).longValue();
        Long tierId = ((Number) rows.getFirst().get("ticket_tier_id")).longValue();
        locks.shareActivity(activityId);
        tiers.lockById(activityId, tierId);
        locks.lockParticipant(activityId, userId);

        String status = jdbc.queryForObject(
                "SELECT status FROM waitlist WHERE id=? AND user_id=?", String.class, id, userId);
        if (CANCELLED.equals(status)) {
            // 重复退出按幂等处理。
            return;
        }
        if (!WAITING.equals(status)) {
            throw new IllegalStateException("候补状态已变更");
        }

        int updated = jdbc.update(
                "UPDATE waitlist SET status=? WHERE id=? AND user_id=? AND status=?",
                CANCELLED, id, userId, WAITING);
        if (updated != 1) {
            String current = jdbc.queryForObject(
                    "SELECT status FROM waitlist WHERE id=? AND user_id=?", String.class, id, userId);
            if (!CANCELLED.equals(current)) {
                throw new IllegalStateException("候补状态已变更");
            }
        }
    }

    public List<Map<String, Object>> mine() {
        Long userId = requireUser();
        return jdbc.queryForList(
                "SELECT w.id,w.activity_id,w.ticket_tier_id,w.status,w.registration_id,w.created_at,"
                        + "a.title,t.tier_name,"
                        + "CASE WHEN w.status=? THEN ("
                        + "  SELECT COUNT(*) FROM waitlist q"
                        + "  WHERE q.ticket_tier_id=w.ticket_tier_id AND q.status=? AND q.id<=w.id"
                        + ") ELSE NULL END AS `position` "
                        + "FROM waitlist w "
                        + "JOIN activity a ON a.id=w.activity_id "
                        + "JOIN ticket_tier t ON t.id=w.ticket_tier_id "
                        + "WHERE w.user_id=? ORDER BY w.id DESC",
                WAITING, WAITING, userId);
    }

    /** The cancellation transaction already holds the activity and tier locks. */
    public void promoteInlineIfReconciliationDisabled(TicketWriteLocks.RegistrationWindow window, Long tierId) {
        if (!reconcileEnabled && window.isOpen()) {
            promote(tiers.selectById(tierId), window);
        }
    }

    /** Caller holds the open activity and tier locks. */
    private void promote(TicketTier tier, TicketWriteLocks.RegistrationWindow window) {
        Long tierId = tier.getId();
        Long activityId = tier.getActivityId();
        int available = tier.getCapacity();
        int promoted = 0;
        int examined = 0;
        // 失效队首也计入检查上限，避免异常数据让单个事务无限扫描。
        while (promoted < available && promoted < maxPromotionsPerTx && examined++ < 2L * maxPromotionsPerTx) {
            List<Map<String, Object>> queue = jdbc.queryForList(
                    "SELECT id,user_id FROM waitlist WHERE ticket_tier_id=? AND status=? ORDER BY id LIMIT 1",
                    tierId, WAITING);
            if (queue.isEmpty()) {
                return;
            }
            long waitlistId = ((Number) queue.getFirst().get("id")).longValue();
            long userId = ((Number) queue.getFirst().get("user_id")).longValue();

            locks.lockParticipant(activityId, userId);
            if (!window.isOpen()) return;
            if (registrations.hasActiveRegistration(activityId, userId)) {
                jdbc.update("UPDATE waitlist SET status=? WHERE id=? AND status=?", INVALID, waitlistId, WAITING);
                continue;
            }

            if (tiers.decrementCapacityIfAvailable(tierId) != 1) {
                throw new IllegalStateException("名额已变更");
            }

            Registration registration = new Registration();
            registration.setUserId(userId);
            registration.setActivityId(activityId);
            registration.setTicketTierId(tierId);
            registration.setTicketCount(1);
            registration.setUnitPrice(tier.getPrice());
            registration.setTotalPrice(tier.getPrice());
            registration.setStatus(1);
            if (registrations.insert(registration) != 1) {
                throw new IllegalStateException("创建递补报名失败");
            }

            if (jdbc.update("UPDATE waitlist SET status=?,registration_id=? WHERE id=? AND status=?",
                    PROMOTED, registration.getId(), waitlistId, WAITING) != 1) {
                throw new IllegalStateException("候补状态已变更");
            }

            var detail = registrations.getRegistrationDetailById(registration.getId());
            if (detail == null) {
                throw new IllegalStateException("报名详情不存在");
            }
            outbox.append("REGISTRATION", new RegistrationNotification(
                    userId, registration.getId(), detail.getTicketCode(), detail.getTierName(),
                    detail.getEventStart() == null ? "" : detail.getEventStart().toString(), 1));
            promoted++;
        }
    }

    /**
     * 空余名额和候补均已持久化，服务重启或一批递补回滚后，后续扫描会重新发现它们。
     * 只跳过正在处理的票档，票档内始终从队首兑现。
     */
    @Scheduled(fixedDelayString = "${app.waitlist.reconcile-ms:2000}")
    public void reconcile() {
        if (!reconcileEnabled) {
            return;
        }
        // 从上次扫描的位置继续，让批次即使遇到繁忙票档也能推进。
        long cursor = lastScannedTierId;
        var candidates = promotionCandidatesAfter(cursor);
        if (candidates.isEmpty() && cursor != 0) {
            lastScannedTierId = 0;
            candidates = promotionCandidatesAfter(0);
        }
        for (var candidate : candidates) {
            lastScannedTierId = candidate.tierId();
            try {
                tx.executeWithoutResult(status -> {
                    locks.tryShareOpenActivity(candidate.activityId()).ifPresent(window -> {
                        TicketTier tier = tiers.tryLockAvailable(candidate.activityId(), candidate.tierId());
                        if (tier != null) {
                            promote(tier, window);
                        }
                    });
                });
            } catch (RuntimeException e) {
                log.warn("waitlist reconcile failed activity={} tier={}", candidate.activityId(), candidate.tierId(), e);
            }
        }
    }

    private record PromotionCandidate(long activityId, long tierId) {
    }

    private List<PromotionCandidate> promotionCandidatesAfter(long tierId) {
        var now = ActivityPhase.campusNow();
        return jdbc.query("""
                SELECT t.activity_id,t.id
                FROM ticket_tier t JOIN activity a ON a.id=t.activity_id
                WHERE t.id>? AND t.capacity>0 AND a.status=1 AND a.registration_start<=? AND a.event_start>? AND EXISTS (
                    SELECT 1 FROM waitlist w WHERE w.ticket_tier_id=t.id AND w.status=?
                ) ORDER BY t.id LIMIT ?
                """, (rs, i) -> new PromotionCandidate(rs.getLong("activity_id"), rs.getLong("id")),
                tierId, now, now, WAITING, reconcileBatch);
    }

    private JoinResult describe(Long id) {
        // 近似排位的计数可能扫描长队列，放在入队事务提交后。
        return jdbc.queryForObject("""
                SELECT w.id,w.status,w.registration_id,CASE WHEN w.status=? THEN (
                    SELECT COUNT(*) FROM waitlist q
                    WHERE q.ticket_tier_id=w.ticket_tier_id AND q.status=? AND q.id<=w.id
                ) END AS queue_position
                FROM waitlist w WHERE w.id=?
                """, (rs, i) -> new JoinResult(rs.getLong("id"), rs.getString("status"),
                rs.getObject("registration_id", Long.class), rs.getObject("queue_position", Integer.class)),
                WAITING, WAITING, id);
    }

    private Long requireUser() {
        Long userId = AuthContext.getUserId();
        if (userId == null) {
            throw new UnauthorizedException("未登录");
        }
        return userId;
    }
}
