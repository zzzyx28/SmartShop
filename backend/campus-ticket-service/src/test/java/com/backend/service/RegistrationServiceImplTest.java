package com.backend.service;

import com.backend.dao.mapper.RegistrationMapper;
import com.backend.contract.ActivityPhase;
import com.backend.dao.mapper.TicketTierMapper;
import com.backend.entity.Registration;
import com.backend.entity.TicketTier;
import com.backend.service.impl.RegistrationServiceImpl;
import com.backend.messaging.OutboxStore;
import com.backend.client.UserClient;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceImplTest {
    private final TicketWriteLocks.RegistrationWindow openWindow = new TicketWriteLocks.RegistrationWindow(
            1, ActivityPhase.campusNow().minusDays(1), ActivityPhase.campusNow().plusDays(1));

    @Mock
    private UserClient userService;
    @Mock
    private ActivityService activityService;
    @Mock
    private RegistrationMapper registrationMapper;
    @Mock
    private TicketTierMapper ticketTierMapper;
    @Mock
    private OutboxStore outbox;
    @Mock private WaitlistService waitlist;
    @Mock private TicketWriteLocks locks;

    @Spy
    @InjectMocks
    private RegistrationServiceImpl registrationService;

    @Test
    void createRegistration_rejectsWhenCapacityDecrementFails() {
        TicketTier tier = new TicketTier();
        tier.setId(100L);
        tier.setCapacity(5);
        tier.setPrice(java.math.BigDecimal.ZERO);

        when(locks.shareActivity(10L)).thenReturn(openWindow);
        when(ticketTierMapper.getDefaultByActivityId(10L)).thenReturn(tier);
        when(ticketTierMapper.lockById(10L, 100L)).thenReturn(tier);
        when(ticketTierMapper.decrementCapacityIfAvailable(100L)).thenReturn(0);

        assertThrows(IllegalStateException.class, () ->
                registrationService.createRegistration(1L, 10L, null));
        verify(ticketTierMapper).decrementCapacityIfAvailable(100L);
    }

    @Test
    void createRegistration_rejectsDuplicateRegistration() {
        TicketTier tier = new TicketTier();
        tier.setId(100L);
        tier.setCapacity(5);

        when(registrationMapper.hasActiveRegistration(10L, 1L)).thenReturn(true);
        when(locks.shareActivity(10L)).thenReturn(openWindow);
        when(ticketTierMapper.getDefaultByActivityId(10L)).thenReturn(tier);
        when(ticketTierMapper.lockById(10L, 100L)).thenReturn(tier);

        assertThrows(IllegalStateException.class, () ->
                registrationService.createRegistration(1L, 10L, null));
        verify(ticketTierMapper, never()).decrementCapacityIfAvailable(anyLong());
    }

    @Test
    void createRegistration_rejectsWhenTierHasWaitlist() {
        TicketTier tier = new TicketTier();
        tier.setId(100L);
        tier.setCapacity(5);
        tier.setPrice(java.math.BigDecimal.ZERO);

        when(locks.shareActivity(10L)).thenReturn(openWindow);
        when(ticketTierMapper.getDefaultByActivityId(10L)).thenReturn(tier);
        when(ticketTierMapper.lockById(10L, 100L)).thenReturn(tier);
        when(waitlist.hasWaitingTier(100L)).thenReturn(true);

        assertThrows(IllegalStateException.class, () ->
                registrationService.createRegistration(1L, 10L, null));
        verify(ticketTierMapper, never()).decrementCapacityIfAvailable(anyLong());
    }

    @Test
    void cancelRegistration_doesNotReleaseCapacityWhenConditionalUpdateLosesRace() {
        Registration registration = activeRegistration();
        doReturn(registration).when(registrationService).getById(9L);
        when(ticketTierMapper.lockById(10L, 100L)).thenReturn(new TicketTier());
        doReturn(false).when(registrationService).update(ArgumentMatchers.<Wrapper<Registration>>any());

        assertThrows(RuntimeException.class, () -> registrationService.cancelRegistration(9L));

        verify(ticketTierMapper, never()).incrementCapacity(anyLong(), anyInt());
    }

    @Test
    void cancelRegistration_releasesCapacityExactlyAfterSuccessfulStateTransition() {
        Registration registration = activeRegistration();
        doReturn(registration).when(registrationService).getById(9L);
        when(locks.shareActivity(10L)).thenReturn(openWindow);
        when(ticketTierMapper.lockById(10L, 100L)).thenReturn(new TicketTier());
        doReturn(true).when(registrationService).update(ArgumentMatchers.<Wrapper<Registration>>any());

        var detail=new com.backend.vo.RegistrationDetail();
        when(registrationMapper.getRegistrationDetailById(9L)).thenReturn(detail);
        registrationService.cancelRegistration(9L);

        verify(ticketTierMapper).incrementCapacity(100L, 1);
        verify(waitlist).promoteInlineIfReconciliationDisabled(openWindow, 100L);
    }

    private Registration activeRegistration() {
        Registration registration = new Registration();
        registration.setId(9L);
        registration.setUserId(1L);
        registration.setActivityId(10L);
        registration.setTicketTierId(100L);
        registration.setTicketCount(1);
        registration.setStatus(1);
        return registration;
    }
}
