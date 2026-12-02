package com.icc.incident.service;

import com.icc.incident.dto.IncidentChangedEvent;
import com.icc.incident.entity.IncidentRef;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.itsm.IncidentStore;
import com.icc.incident.itsm.IncidentStore.ChangedIncident;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The look for changes in ServiceNow, and what it announces to the screens (D44). */
class IncidentChangeFeedTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 28, 15, 0, 0);

    private IncidentStore store;
    private IncidentRefService refs;
    private IncidentEventBroadcaster broadcaster;
    private IncidentChangeFeed feed;

    @BeforeEach
    void setUp() {
        store = mock(IncidentStore.class);
        refs = mock(IncidentRefService.class);
        broadcaster = mock(IncidentEventBroadcaster.class);
        feed = new IncidentChangeFeed(store, refs, broadcaster);
        when(refs.forKey(anyString(), anyString())).thenAnswer(invocation -> {
            IncidentRef ref = new IncidentRef(invocation.getArgument(0), invocation.getArgument(1));
            ReflectionTestUtils.setField(ref, "id", 8L);
            return ref;
        });
    }

    private static ChangedIncident changed(String sysId, String number, IncidentState state, LocalDateTime at) {
        return new ChangedIncident(sysId, number, state, "sn-ananya", at);
    }

    @Test
    void theFirstLook_onlyLearns_andAnnouncesNothing() {
        when(store.changedRecently(IncidentChangeFeed.WINDOW_MINUTES)).thenReturn(List.of(changed("s1", "INC0010008", IncidentState.NEW, T0)));

        feed.poll();

        verify(broadcaster, never()).publish(any(), any());
    }

    @Test
    void aChangeAfterTheFirstLook_isAnnounced_withTheIdOfIcc_andTheCallerForTheFilter() {
        when(store.changedRecently(IncidentChangeFeed.WINDOW_MINUTES)).thenReturn(
                List.of(changed("s1", "INC0010008", IncidentState.NEW, T0)),
                List.of(changed("s1", "INC0010008", IncidentState.IN_PROGRESS, T0.plusSeconds(20))));

        feed.poll();
        feed.poll();

        ArgumentCaptor<IncidentChangedEvent> event = ArgumentCaptor.forClass(IncidentChangedEvent.class);
        verify(broadcaster).publish(event.capture(), eq("sn-ananya"));
        assertEquals(8L, event.getValue().id());
        assertEquals("INC0010008", event.getValue().number());
        assertEquals("IN_PROGRESS", event.getValue().state());
    }

    @Test
    void theSameUpdate_isAnnouncedOnce_evenWhileItStaysInTheWindow() {
        ChangedIncident later = changed("s1", "INC0010008", IncidentState.IN_PROGRESS, T0.plusSeconds(20));
        when(store.changedRecently(IncidentChangeFeed.WINDOW_MINUTES)).thenReturn(
                List.of(changed("s1", "INC0010008", IncidentState.NEW, T0)), List.of(later), List.of(later), List.of(later));

        feed.poll();
        feed.poll();
        feed.poll();
        feed.poll();

        verify(broadcaster, times(1)).publish(any(), any());
    }

    @Test
    void aSecondChangeOfTheSameIncident_isAnnouncedAgain() {
        when(store.changedRecently(IncidentChangeFeed.WINDOW_MINUTES)).thenReturn(
                List.of(changed("s1", "INC0010008", IncidentState.NEW, T0)),
                List.of(changed("s1", "INC0010008", IncidentState.IN_PROGRESS, T0.plusSeconds(20))),
                List.of(changed("s1", "INC0010008", IncidentState.RESOLVED, T0.plusSeconds(90))));

        feed.poll();
        feed.poll();
        feed.poll();

        verify(broadcaster, times(2)).publish(any(), any());
    }

    @Test
    void anIncidentMadeInThePortal_thatIsNewToTheFeed_isAnnounced_andGetsAKey() {
        when(store.changedRecently(IncidentChangeFeed.WINDOW_MINUTES)).thenReturn(
                List.of(),
                List.of(changed("s9", "INC0010020", IncidentState.NEW, T0.plusSeconds(30))));

        feed.poll();
        feed.poll();

        verify(refs).forKey("s9", "INC0010020");
        verify(broadcaster, times(1)).publish(any(), any());
    }

    @Test
    void whenServiceNowDoesNotAnswer_theLookIsSkipped_andTheNextOneStillWorks() {
        when(store.changedRecently(IncidentChangeFeed.WINDOW_MINUTES))
                .thenReturn(List.of(changed("s1", "INC0010008", IncidentState.NEW, T0)))
                .thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null))
                .thenReturn(List.of(changed("s1", "INC0010008", IncidentState.CLOSED, T0.plusSeconds(60))));

        feed.poll();
        feed.poll();
        feed.poll();

        verify(broadcaster, times(1)).publish(any(), any());
    }
}
