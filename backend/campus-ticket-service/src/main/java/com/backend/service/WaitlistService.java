package com.backend.service;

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
 * 活动候补队列。
 *
 * <p>进入 Ticket 业务变更后，先锁定 activity 行，再按 activity → ticket_tier →
 * registration/waitlist 的固定顺序访问数据。活动级锁换来了跨票档的互斥和可解释的
 * 入队顺序，代价是同一活动的写入串行化；不同活动互不阻塞。</p>
 *
 * <p>递补在取消事务中同步完成，单次最多 {@code app.waitlist.max-promotions-per-transaction}
 * 个；未完成的递补由 {@link #reconcile()} 定时续跑。</p>
 */
@Slf4j
@Service
public class WaitlistService {

    static final String WAITING = "WAITING";
    static final String PROMOTED = "PROMOTED";
    static final String CANCELLED = "CANCELLED";
    static final String INVALID = "INVALID";

    private final JdbcTemplate jdbc;
    private final TicketTierMapper tiers;
    private final RegistrationMapper registrations;
    private final OutboxStore outbox;
    private final TransactionTemplate tx;
    private final int maxPromotionsPerTx;
    private final int reconcileBatch;
    private final boolean reconcileEnabled;

    public WaitlistService(JdbcTemplate jdbc,
                           TicketTierMapper tiers,
                           RegistrationMapper registrations,
                           OutboxStore outbox,
                           PlatformTransactionManager transactionManager,
                           @Value("${app.waitlist.max-promotions-per-transaction:100}") int maxPromotionsPerTx,
                           @Value("${app.waitlist.reconcile-batch:100}") int reconcileBatch,
                           @Value("${app.waitlist.reconcile-enabled:true}") boolean reconcileEnabled) {
        this.jdbc = jdbc;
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

    /** Caller must hold the activity row lock and a transaction. */
    public void lockActivity(Long id) {
        if (id == null || jdbc.queryForList("SELECT id FROM activity WHERE id=? FOR UPDATE", id).isEmpty()) {
            throw new IllegalStateException("活动不存在");
        }
    }

    public boolean hasWaitingActivity(Long activityId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM waitlist WHERE activity_id=? AND status=?",
                Integer.class, activityId, WAITING) > 0;
    }

    public boolean hasWaitingUser(Long activityId, Long userId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM waitlist WHERE activity_id=? AND user_id=? AND status=?",
                Integer.class, activityId, userId, WAITING) > 0;
    }

    public boolean hasWaitingTier(Long tierId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM waitlist WHERE ticket_tier_id=? AND status=?",
                Integer.class, tierId, WAITING) > 0;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JoinResult join(Long activityId, Long tierId) {
        Long userId = requireUser();
        lockActivity(activityId);

        Map<String, Object> activity = jdbc.queryForMap("SELECT status FROM activity WHERE id=?", activityId);
        if (((Number) activity.get("status")).intValue() != 1) {
            throw new IllegalStateException("活动未开放");
        }

        TicketTier tier = tiers.selectById(tierId);
        if (tier == null || !activityId.equals(tier.getActivityId())) {
            throw new IllegalArgumentException("票档不存在");
        }

        int active = jdbc.queryForObject(
                "SELECT COUNT(*) FROM registration WHERE activity_id=? AND user_id=? AND status=1",
                Integer.class, activityId, userId);
        if (active > 0) {
            // 入队后立即被递补、但响应丢失时，重试按幂等返回已递补结果。
            Integer promoted = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM waitlist w JOIN registration r ON r.id=w.registration_id "
                            + "WHERE w.activity_id=? AND w.user_id=? AND w.status=? AND r.status=1",
                    Integer.class, activityId, userId, PROMOTED);
            if (promoted > 0) {
                return describe(activityId, userId);
            }
            throw new IllegalStateException("已有报名或候补");
        }

        List<Map<String, Object>> waiting = jdbc.queryForList(
                "SELECT id,ticket_tier_id FROM waitlist WHERE activity_id=? AND user_id=? AND status=?",
                activityId, userId, WAITING);
        if (!waiting.isEmpty()) {
            long existingTier = ((Number) waiting.getFirst().get("ticket_tier_id")).longValue();
            if (existingTier == tierId.longValue()) {
                // 同一票档重复提交按幂等处理，返回当前队内状态。
                return describe(activityId, userId);
            }
            throw new IllegalStateException("您已在其他票档候补");
        }

        if (tier.getCapacity() != null && tier.getCapacity() > 0 && !hasWaitingTier(tierId)) {
            throw new IllegalStateException("当前有空余名额，请直接报名");
        }

        jdbc.update("INSERT INTO waitlist(activity_id,ticket_tier_id,user_id) VALUES(?,?,?)",
                activityId, tierId, userId);
        promote(activityId, tierId);
        return describe(activityId, userId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void leave(Long id) {
        Long userId = requireUser();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT activity_id FROM waitlist WHERE id=? AND user_id=?", id, userId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("候补不存在");
        }
        Long activityId = ((Number) rows.getFirst().get("activity_id")).longValue();
        lockActivity(activityId);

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

    /**
     * Caller holds the activity row lock and transaction. Promotes at most
     * {@code maxPromotionsPerTx} waiters; the scheduled reconciler continues if
     * capacity remains.
     */
    public int promote(Long activityId, Long tierId) {
        Map<String, Object> activity = jdbc.queryForMap("SELECT status FROM activity WHERE id=?", activityId);
        if (((Number) activity.get("status")).intValue() != 1) {
            return 0;
        }

        int promoted = 0;
        int examined = 0;
        // 失效队首也计入检查上限，避免异常数据让单个事务无限扫描。
        while (promoted < maxPromotionsPerTx && examined++ < maxPromotionsPerTx * 2) {
            TicketTier tier = tiers.selectById(tierId);
            if (tier == null || tier.getCapacity() == null || tier.getCapacity() <= 0) {
                return promoted;
            }

            List<Map<String, Object>> queue = jdbc.queryForList(
                    "SELECT id,user_id FROM waitlist WHERE ticket_tier_id=? AND status=? ORDER BY id LIMIT 1",
                    tierId, WAITING);
            if (queue.isEmpty()) {
                return promoted;
            }
            long waitlistId = ((Number) queue.getFirst().get("id")).longValue();
            long userId = ((Number) queue.getFirst().get("user_id")).longValue();

            int active = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM registration WHERE activity_id=? AND user_id=? AND status=1",
                    Integer.class, activityId, userId);
            if (active > 0) {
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
        return promoted;
    }

    /**
     * 续跑未完成的递补。取消事务和活动重开都可能留下“有容量、有候补”的状态；
     * 定时扫描按活动加锁，重复执行安全。
     */
    @Scheduled(fixedDelayString = "${app.waitlist.reconcile-ms:2000}")
    public void reconcile() {
        if (!reconcileEnabled) {
            return;
        }
        List<Map<String, Object>> candidates = jdbc.queryForList(
                "SELECT t.activity_id,t.id AS ticket_tier_id "
                        + "FROM ticket_tier t JOIN activity a ON a.id=t.activity_id "
                        + "WHERE t.capacity>0 AND a.status=1 AND EXISTS ("
                        + "  SELECT 1 FROM waitlist w WHERE w.ticket_tier_id=t.id AND w.status=?"
                        + ") ORDER BY t.id LIMIT " + reconcileBatch,
                WAITING);
        for (Map<String, Object> row : candidates) {
            Long activityId = ((Number) row.get("activity_id")).longValue();
            Long tierId = ((Number) row.get("ticket_tier_id")).longValue();
            try {
                tx.executeWithoutResult(status -> {
                    lockActivity(activityId);
                    promote(activityId, tierId);
                });
            } catch (RuntimeException e) {
                log.warn("waitlist reconcile failed activity={} tier={}", activityId, tierId, e);
            }
        }
    }

    private JoinResult describe(Long activityId, Long userId) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT id,status,registration_id,ticket_tier_id FROM waitlist "
                        + "WHERE activity_id=? AND user_id=? ORDER BY id DESC LIMIT 1",
                activityId, userId);
        long id = ((Number) row.get("id")).longValue();
        String status = (String) row.get("status");
        Long registrationId = row.get("registration_id") == null
                ? null : ((Number) row.get("registration_id")).longValue();
        Integer position = null;
        if (WAITING.equals(status)) {
            position = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM waitlist WHERE ticket_tier_id=? AND status=? AND id<=?",
                    Integer.class, row.get("ticket_tier_id"), WAITING, id);
        }
        return new JoinResult(id, status, registrationId, position);
    }

    private Long requireUser() {
        Long userId = AuthContext.getUserId();
        if (userId == null) {
            throw new UnauthorizedException("未登录");
        }
        return userId;
    }
}
