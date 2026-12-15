package com.backend.service;

import java.util.List;
import java.util.Map;

import com.backend.contract.ActivityDto;
import com.backend.contract.ActivityHistoryPage;
import com.backend.contract.RegistrationDto;
import com.backend.vo.DashboardData;
import com.backend.vo.RegistrationDetail;
import com.backend.vo.UserProfileVo;

public interface AiService {

    enum ActivityPeriod { PAST_YEAR, PAST_MONTH, THIS_YEAR, CUSTOM }

    void cancelRegistration(Long registrationId);

    RegistrationDto createRegistration(Long activityId, String activityCode, String tierName);

    RegistrationDetail getRegistrationDetail(Long registrationId);

    List<RegistrationDetail> getMyRegistrations();

    ActivityDto getActivityByTicketCode(String ticketCode);

    List<ActivityDto> searchActivities(String activityType, String venue, String dateStr);

    ActivityHistoryPage searchActivityHistory(ActivityPeriod period, String startDate, String endDate,
            Integer page, String activityType, String venue);

    List<ActivityDto> getActivitiesByClub(String clubName);

    List<ActivityDto> listUpcomingActivities(Integer limit);

    DashboardData getDashboardOverview();

    UserProfileVo getCurrentUserProfile();

    List<Map<String, Object>> getActivityStats(String activityTitle);
}
