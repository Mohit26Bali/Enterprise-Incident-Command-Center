package com.icc.incident.service;

import com.icc.incident.dto.IncidentStatsResponse;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.exception.ServiceNowUnavailableException;
import com.icc.incident.itsm.IncidentStore;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The dashboard numbers when ServiceNow does the counting (D44). */
class ServiceNowIncidentStatsServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    private IncidentStore store;
    private ServiceNowIncidentStatsService service;
    private final long[] now = {1_000_000L};

    @BeforeEach
    void setUp() {
        store = mock(IncidentStore.class);
        // the work is done at once on the calling thread, and the clock is moved by the test
        service = new ServiceNowIncidentStatsService(store, Runnable::run, () -> now[0]);
    }

    @Test
    void stats_combinesTheCountsOfServiceNow_andTheDailyBuckets() {
        Map<IncidentState, Long> states = new EnumMap<>(IncidentState.class);
        states.put(IncidentState.NEW, 4L);
        states.put(IncidentState.IN_PROGRESS, 3L);
        states.put(IncidentState.ON_HOLD, 1L);
        states.put(IncidentState.RESOLVED, 2L);
        states.put(IncidentState.CLOSED, 5L);
        when(store.countByState()).thenReturn(states);
        when(store.countByPriority()).thenReturn(Map.of(4, 9L, 1, 2L, 3, 4L));
        when(store.countCriticalOpen()).thenReturn(2L);
        when(store.createdTimes(3)).thenReturn(List.of(
                LocalDateTime.of(2026, 11, 28, 9, 0), LocalDateTime.of(2026, 11, 28, 15, 0), LocalDateTime.of(2026, 11, 26, 8, 0)));
        when(store.resolvedTimes(3)).thenReturn(List.of(LocalDateTime.of(2026, 11, 27, 10, 0), LocalDateTime.of(2026, 11, 28, 12, 4)));

        IncidentStatsResponse stats = service.stats(3, TODAY);

        assertEquals(15L, stats.total());
        assertEquals(8L, stats.open(), "open is New, In Progress and On Hold");
        assertEquals(2L, stats.criticalOpen());
        assertEquals(1L, stats.resolvedToday(), "resolved today is today's bar of the chart, in the zone of the application");
        assertEquals(1L, stats.daily().get(2).resolved());
        assertEquals(4L, stats.byState().get("NEW"));
        assertEquals(List.of(1, 3, 4), List.copyOf(stats.byPriority().keySet()), "priorities are sorted");
        assertEquals(3, stats.daily().size());
        assertEquals(LocalDate.of(2026, 11, 26), stats.daily().get(0).date());
        assertEquals(1L, stats.daily().get(0).created());
        assertEquals(0L, stats.daily().get(1).created());
        assertEquals(1L, stats.daily().get(1).resolved());
        assertEquals(2L, stats.daily().get(2).created());
    }

    @Test
    void stats_withNoIncidents_returnsZerosForEveryDay() {
        when(store.countByState()).thenReturn(new EnumMap<>(IncidentState.class));
        when(store.countByPriority()).thenReturn(Map.of());
        when(store.createdTimes(7)).thenReturn(List.of());
        when(store.resolvedTimes(7)).thenReturn(List.of());

        IncidentStatsResponse stats = service.stats(7, TODAY);

        assertEquals(0L, stats.total());
        assertEquals(7, stats.daily().size());
        assertEquals(0L, stats.daily().get(6).created());
    }

    @Test
    void aTimeBeforeTheFirstDay_isNotCounted() {
        when(store.countByState()).thenReturn(new EnumMap<>(IncidentState.class));
        when(store.countByPriority()).thenReturn(Map.of());
        // the query starts a day earlier than the window, so the older time must be left out
        when(store.createdTimes(3)).thenReturn(List.of(LocalDateTime.of(2026, 11, 25, 23, 0)));
        when(store.resolvedTimes(3)).thenReturn(List.of());

        IncidentStatsResponse stats = service.stats(3, TODAY);

        assertEquals(0L, stats.daily().stream().mapToLong(d -> d.created()).sum());
    }

    @Test
    void whenServiceNowDoesNotAnswer_theAnswerIsServiceUnavailable() {
        when(store.countByState()).thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null));

        assertThrows(ServiceNowUnavailableException.class, () -> service.stats(7, TODAY));
    }

    private void serviceNowHas(long newIncidents) {
        Map<IncidentState, Long> states = new EnumMap<>(IncidentState.class);
        states.put(IncidentState.NEW, newIncidents);
        when(store.countByState()).thenReturn(states);
        when(store.countByPriority()).thenReturn(Map.of());
        when(store.createdTimes(7)).thenReturn(List.of());
        when(store.resolvedTimes(7)).thenReturn(List.of());
    }

    @Test
    void anAnswerIsKeptForAFewSeconds_soTheDashboardIsNotAskedToWaitForServiceNowEveryTime() {
        serviceNowHas(4L);

        assertEquals(4L, service.stats(7).total());
        now[0] += 5_000;
        assertEquals(4L, service.stats(7).total());

        org.mockito.Mockito.verify(store, org.mockito.Mockito.times(1)).countByState();
    }

    @Test
    void anOldAnswer_isReturnedAtOnce_andANewOneIsFetchedForTheNextRequest() {
        serviceNowHas(4L);
        assertEquals(4L, service.stats(7).total());

        serviceNowHas(9L);
        now[0] += 20_000;

        assertEquals(4L, service.stats(7).total(), "the old answer comes back at once");
        assertEquals(9L, service.stats(7).total(), "and the refresh has made the next one new");
    }

    @Test
    void whenTheRefreshFails_theOldAnswerStaysAndTheDashboardKeepsWorking() {
        serviceNowHas(4L);
        service.stats(7);
        when(store.countByState()).thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null));
        now[0] += 20_000;

        assertEquals(4L, service.stats(7).total());
        assertEquals(4L, service.stats(7).total());
    }

    @Test
    void theFirstAnswerEverNeedsServiceNow_soItsFailureIsReported() {
        when(store.countByState()).thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null));

        assertThrows(ServiceNowUnavailableException.class, () -> service.stats(7));
    }

    @Test
    void warmUp_fillsTheCache_soTheFirstDashboardIsNotCold() {
        serviceNowHas(4L);
        when(store.createdTimes(30)).thenReturn(List.of());
        when(store.resolvedTimes(30)).thenReturn(List.of());

        service.warmUp();
        org.mockito.Mockito.clearInvocations(store);

        assertEquals(4L, service.stats(7).total());
        org.mockito.Mockito.verify(store, org.mockito.Mockito.never()).countByState();
    }
}
