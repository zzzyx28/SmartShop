package com.backend.service;
import com.backend.client.RegistrationClient;
import com.backend.client.ActivityClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.backend.contract.ActivityDto;
import com.backend.contract.ActivityHistoryPage;
import com.backend.contract.RegistrationDto;
import com.backend.exception.UnauthorizedException;
import com.backend.service.impl.AiServiceImpl;
import com.backend.util.AiRequestContext;

@ExtendWith(MockitoExtension.class)
class AiServiceImplTest {

    @Mock
    private RegistrationClient registrationService;

    @Mock
    private ActivityClient activityService;

    @Mock
    private Clock campusClock;

    @InjectMocks
    private AiServiceImpl aiService;

    @AfterEach
    void tearDown() {
        AiRequestContext.clear();
    }

    @Test
    void createRegistration_usesAuthenticatedUserFromContext() {
        AiRequestContext.set(new AiRequestContext.Holder(7L, "alice123", 1));

        ActivityDto activity = new ActivityDto();
        activity.setId(10L);
        when(activityService.getById(10L)).thenReturn(activity);

        RegistrationDto saved = new RegistrationDto();
        saved.setId(99L);
        when(registrationService.createRegistration(7L, 10L, "普通票")).thenReturn(saved);

        RegistrationDto result = aiService.createRegistration(10L, null, "普通票");

        assertEquals(99L, result.getId());
        verify(registrationService).createRegistration(7L, 10L, "普通票");
    }

    @Test
    void createRegistration_requiresLogin() {
        assertThrows(UnauthorizedException.class, () -> aiService.createRegistration(10L, null, null));
    }

    @Test
    void createRegistration_resolvesActivityByCode() {
        AiRequestContext.set(new AiRequestContext.Holder(7L, "alice123", 1));

        ActivityDto activity = new ActivityDto();
        activity.setId(10L);
        when(activityService.getByActivityCode("ACT-ALGO-001")).thenReturn(activity);
        when(registrationService.createRegistration(eq(7L), eq(10L), eq(null))).thenReturn(new RegistrationDto());

        aiService.createRegistration(null, "ACT-ALGO-001", null);

        verify(registrationService).createRegistration(7L, 10L, null);
    }

    @Test
    void pastYearUsesCampusCalendarAndPreservesPagination() {
        when(campusClock.instant()).thenReturn(Instant.parse("2026-12-13T16:30:00Z"));
        when(campusClock.getZone()).thenReturn(ZoneId.of("Asia/Shanghai"));
        var response = new ActivityHistoryPage(LocalDate.of(2025, 12, 14), LocalDate.of(2026, 12, 14),
                2, 10, 0, false, List.of());
        when(activityService.searchActivityHistory("2025-12-14", "2026-12-14", 2, null, "图书馆"))
                .thenReturn(response);

        assertEquals(response, aiService.searchActivityHistory(AiService.ActivityPeriod.PAST_YEAR,
                null, null, 2, null, " 图书馆 "));
    }

    @Test
    void validatesTheDateRangeBeforeCallingTicketService() {
        assertThrows(IllegalArgumentException.class, () -> aiService.searchActivityHistory(
                null, "2026-03-02", "2026-03-01", 1, null, null));
        assertThrows(IllegalArgumentException.class, () -> aiService.searchActivityHistory(
                null, "2026-02-30", "2026-03-01", 1, null, null));
        assertThrows(IllegalArgumentException.class, () -> aiService.searchActivityHistory(
                null, "2026-03-01", "2026-03-02", 0, null, null));
        verifyNoInteractions(activityService, campusClock);
    }
}
