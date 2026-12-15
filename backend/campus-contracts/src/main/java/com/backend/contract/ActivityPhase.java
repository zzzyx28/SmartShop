package com.backend.contract;

import java.time.LocalDateTime;
import java.time.ZoneId;

public enum ActivityPhase {
    SCHEDULED, OPEN, CLOSED, IN_PROGRESS, STARTED, ENDED;

    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Shanghai");

    public static LocalDateTime campusNow() {
        return LocalDateTime.now(CAMPUS_ZONE);
    }

    public static ActivityPhase at(Integer enabled, LocalDateTime registrationStart,
            LocalDateTime eventStart, LocalDateTime eventEnd, LocalDateTime now) {
        if (eventStart != null && !now.isBefore(eventStart)) {
            if (eventEnd != null && !now.isBefore(eventEnd)) return ENDED;
            return eventEnd == null ? STARTED : IN_PROGRESS;
        }
        if (!Integer.valueOf(1).equals(enabled)) return CLOSED;
        if (registrationStart != null && now.isBefore(registrationStart)) return SCHEDULED;
        return OPEN;
    }
}
