package com.backend.service.impl;

import com.backend.contract.ActivityHistoryPage;
import com.backend.contract.ActivityPhase;
import com.backend.dao.mapper.ActivityMapper;
import com.backend.dao.mapper.TicketTierMapper;
import com.backend.entity.Activity;
import com.backend.entity.TicketTier;
import com.backend.service.ActivityService;
import com.backend.service.TicketWriteLocks;
import com.backend.service.WaitlistService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class ActivityServiceImpl extends ServiceImpl<ActivityMapper, Activity> implements ActivityService {
    private static final int HISTORY_PAGE_SIZE = 10;

    @Autowired
    private TicketTierMapper ticketTierMapper;

    @Autowired
    private WaitlistService waitlist;

    @Autowired
    private TicketWriteLocks locks;

    @Autowired
    private JdbcTemplate jdbc;

    @Override
    public Activity getByTicketCode(String ticketCode) {
        TicketTier tier = ticketTierMapper.getByTicketCode(ticketCode);
        if (tier == null) {
            return null;
        }
        return getByIdWithTiers(tier.getActivityId());
    }

    @Override
    public Activity getByActivityCode(String activityCode) {
        LambdaQueryWrapper<Activity> q = new LambdaQueryWrapper<>();
        q.eq(Activity::getActivityCode, activityCode);
        return getOne(q);
    }

    @Override
    public List<Activity> listWithTiers() {
        List<Activity> activities = list();
        for (Activity activity : activities) {
            activity.setTierList(ticketTierMapper.listByActivityId(activity.getId()));
        }
        return activities;
    }

    @Override
    public Activity getByIdWithTiers(Long id) {
        Activity activity = getById(id);
        if (activity == null) {
            return null;
        }
        activity.setTierList(ticketTierMapper.listByActivityId(id));
        return activity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveWithTiers(Activity activity) {
        List<TicketTier> tierList = activity.getTierList() == null ? List.of() : activity.getTierList();
        prepareActivityAndTiers(activity, tierList, true);
        validateTierList(tierList);

        boolean ok = save(activity);
        if (!ok) {
            return false;
        }
        for (TicketTier tier : tierList) {
            tier.setId(null);
            tier.setActivityId(activity.getId());
            ticketTierMapper.insert(tier);
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public boolean updateWithTiers(Activity activity) {
        locks.lockActivityForUpdate(activity.getId());
        Activity existing = getById(activity.getId());
        if (existing == null) {
            throw new IllegalStateException("活动不存在");
        }

        boolean hasWaiting = waitlist.hasWaitingActivity(activity.getId());
        List<TicketTier> tierList = activity.getTierList();
        if (activity.getActivityCode() == null || activity.getActivityCode().isBlank()) {
            activity.setActivityCode(existing.getActivityCode());
        }

        // 不传 tierList 视为只更新活动字段，例如管理员关闭或重开活动。
        if (tierList == null) {
            return updateById(activity);
        }

        List<TicketTier> existingTiers = ticketTierMapper.listByActivityId(activity.getId());
        if (hasWaiting && tiersChanged(existingTiers, tierList)) {
            // 候补期间只允许改活动字段，禁止增删票档、改价格或改名额，避免队列依据失效。
            throw new IllegalStateException("活动存在候补，暂不能修改票档或名额");
        }
        if (hasWaiting) {
            return updateById(activity);
        }

        prepareActivityAndTiers(activity, tierList, false);
        validateTierList(tierList);
        Set<Long> existingIds = new HashSet<>(existingTiers.stream().map(TicketTier::getId).toList());
        for (TicketTier tier : tierList) {
            if (tier.getId() != null && !existingIds.contains(tier.getId())) {
                throw new IllegalArgumentException("票档不属于该活动");
            }
        }

        boolean ok = updateById(activity);
        if (!ok) {
            return false;
        }

        Set<Long> submittedIds = new HashSet<>();
        for (TicketTier tier : tierList) {
            tier.setActivityId(activity.getId());
            if (tier.getId() != null) {
                submittedIds.add(tier.getId());
                ticketTierMapper.updateById(tier);
            } else {
                ticketTierMapper.insert(tier);
                if (tier.getId() != null) {
                    submittedIds.add(tier.getId());
                }
            }
        }

        for (TicketTier existingTier : existingTiers) {
            if (submittedIds.contains(existingTier.getId())) {
                continue;
            }
            int refs = ticketTierMapper.countRegistrationRefsByTierId(existingTier.getId());
            if (refs == 0) {
                ticketTierMapper.deleteById(existingTier.getId());
            }
        }
        return true;
    }

    /**
     * 候补期间票档只读。传入字段为 null 时视为未修改，避免部分更新被误判为结构变更。
     */
    private boolean tiersChanged(List<TicketTier> existing, List<TicketTier> submitted) {
        if (submitted == null) {
            return false;
        }
        if (submitted.isEmpty() || submitted.size() != existing.size()) {
            return true;
        }
        Set<Long> seen = new HashSet<>();
        for (TicketTier tier : submitted) {
            if (tier.getId() == null || !seen.add(tier.getId())) {
                return true;
            }
            TicketTier current = existing.stream()
                    .filter(item -> Objects.equals(item.getId(), tier.getId()))
                    .findFirst()
                    .orElse(null);
            if (current == null) {
                return true;
            }
            if (tier.getTicketCode() != null && !Objects.equals(current.getTicketCode(), tier.getTicketCode())) {
                return true;
            }
            if (tier.getTierName() != null && !Objects.equals(current.getTierName(), tier.getTierName())) {
                return true;
            }
            if (tier.getPrice() != null && !Objects.equals(current.getPrice(), tier.getPrice())) {
                return true;
            }
            if (tier.getOriginalPrice() != null && !Objects.equals(current.getOriginalPrice(), tier.getOriginalPrice())) {
                return true;
            }
            if (tier.getCapacity() != null && !Objects.equals(current.getCapacity(), tier.getCapacity())) {
                return true;
            }
            if (tier.getIsDefault() != null && !Objects.equals(current.getIsDefault(), tier.getIsDefault())) {
                return true;
            }
        }
        return seen.size() != existing.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public boolean deleteActivity(Long id) {
        locks.lockActivityForUpdate(id);
        int refs = jdbc.queryForObject(
                "SELECT (SELECT COUNT(*) FROM registration WHERE activity_id=?)"
                        + " + (SELECT COUNT(*) FROM waitlist WHERE activity_id=?)",
                Integer.class, id, id);
        if (refs > 0) {
            throw new IllegalStateException("活动存在报名或候补，不能删除");
        }
        return removeById(id);
    }

    private void validateTierList(List<TicketTier> tierList) {
        if (tierList.isEmpty()) {
            throw new RuntimeException("至少需要一个票档");
        }
        int defaultCount = 0;
        List<String> codes = new ArrayList<>();
        for (TicketTier tier : tierList) {
            if (tier.getTicketCode() == null || tier.getTicketCode().isBlank()) {
                throw new RuntimeException("票种编码不能为空");
            }
            if (tier.getTierName() == null || tier.getTierName().isBlank()) {
                throw new RuntimeException("票档名称不能为空");
            }
            if (tier.getPrice() == null) {
                throw new RuntimeException("票价不能为空");
            }
            if (tier.getCapacity() == null || tier.getCapacity() < 0) {
                throw new RuntimeException("名额不能小于 0");
            }
            if (codes.contains(tier.getTicketCode())) {
                throw new RuntimeException("同一活动下票种编码不能重复");
            }
            codes.add(tier.getTicketCode());
            if (tier.getIsDefault() != null && tier.getIsDefault() == 1) {
                defaultCount++;
            }
        }
        if (defaultCount != 1) {
            throw new RuntimeException("必须且仅能设置一个默认票档");
        }
    }

    private void prepareActivityAndTiers(Activity activity, List<TicketTier> tierList, boolean isCreate) {
        if (activity.getActivityCode() == null || activity.getActivityCode().isBlank()) {
            activity.setActivityCode(generateCode("ACT"));
        }
        for (TicketTier tier : tierList) {
            if (tier.getTicketCode() == null || tier.getTicketCode().isBlank()) {
                tier.setTicketCode(generateCode("TCK"));
            }
        }
    }

    private String generateCode(String prefix) {
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return prefix + "-" + token;
    }

    @Override
    public List<Activity> searchActivities(String activityType, String venue,
            LocalDateTime startTime, LocalDateTime endTime) {
        return list(activityFilters(activityType, venue, startTime, endTime)
                .eq(Activity::getStatus, 1).orderByAsc(Activity::getEventStart));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityHistoryPage searchActivityHistory(LocalDate startDate, LocalDate endDate, int page,
            String activityType, String venue) {
        if (startDate.isAfter(endDate) || page < 1) {
            throw new IllegalArgumentException("开始日期不能晚于结束日期，页码从 1 开始");
        }
        var query = activityFilters(activityType, venue, startDate.atStartOfDay(), null)
                .lt(Activity::getEventStart, endDate.plusDays(1).atStartOfDay());
        long total = count(query);
        long offset = (page - 1L) * HISTORY_PAGE_SIZE;
        List<ActivityHistoryPage.Item> items = List.of();
        if (offset < total) {
            items = list(query.select(Activity::getId, Activity::getActivityCode, Activity::getTitle,
                            Activity::getActivityType, Activity::getClubName, Activity::getVenue,
                            Activity::getEventStart)
                    .orderByDesc(Activity::getEventStart, Activity::getId)
                    .last("LIMIT " + HISTORY_PAGE_SIZE + " OFFSET " + offset)).stream()
                    .map(a -> new ActivityHistoryPage.Item(a.getId(), a.getActivityCode(), a.getTitle(),
                            a.getActivityType(), a.getClubName(), a.getVenue(), a.getEventStart()))
                    .toList();
        }
        return new ActivityHistoryPage(startDate, endDate, page, HISTORY_PAGE_SIZE, total,
                offset + HISTORY_PAGE_SIZE < total, items);
    }

    private LambdaQueryWrapper<Activity> activityFilters(String activityType, String venue,
            LocalDateTime startTime, LocalDateTime endTime) {
        LambdaQueryWrapper<Activity> q = new LambdaQueryWrapper<>();
        return q.eq(activityType != null && !activityType.isBlank(), Activity::getActivityType, activityType)
                .like(venue != null && !venue.isBlank(), Activity::getVenue, venue)
                .ge(startTime != null, Activity::getEventStart, startTime)
                .le(endTime != null, Activity::getEventStart, endTime);
    }

    @Override
    public List<Activity> listByClubName(String clubName) {
        LambdaQueryWrapper<Activity> q = new LambdaQueryWrapper<>();
        q.eq(Activity::getClubName, clubName)
                .eq(Activity::getStatus, 1)
                .orderByAsc(Activity::getEventStart);
        return list(q);
    }

    @Override
    public List<Activity> listUpcoming(int limit) {
        int n = Math.min(Math.max(limit, 1), 30);
        LambdaQueryWrapper<Activity> q = new LambdaQueryWrapper<>();
        q.eq(Activity::getStatus, 1)
                .gt(Activity::getEventStart, ActivityPhase.campusNow())
                .orderByAsc(Activity::getEventStart, Activity::getId)
                .last("LIMIT " + n);
        return list(q);
    }
}
