package com.backend.contract;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record ActivityHistoryPage(LocalDate startDate, LocalDate endDate, int page, int pageSize,
                                  long total, boolean hasMore, List<Item> activities) {

    public record Item(Long id, String activityCode, String title, String activityType, String clubName,
                       String venue, LocalDateTime eventStart) {}
}
