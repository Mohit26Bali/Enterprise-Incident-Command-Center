package com.icc.majorincident.service;

import com.icc.common.audit.AuditService;
import com.icc.common.error.ConflictException;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import com.icc.common.page.PageResponse;
import com.icc.majorincident.client.IncidentClient;
import com.icc.majorincident.client.IncidentClient.IncidentDto;
import com.icc.majorincident.client.IncidentClient.IncidentKey;
import com.icc.majorincident.client.IncidentClient.MoveRequest;
import com.icc.majorincident.dto.DeclareMajorIncidentRequest;
import com.icc.majorincident.dto.MajorIncidentDetailResponse;
import com.icc.majorincident.dto.MajorIncidentResponse;
import com.icc.majorincident.dto.MajorIncidentStatsResponse;
import com.icc.majorincident.entity.MajorIncidentRef;
import com.icc.majorincident.entity.MajorIncidentStatus;
import com.icc.majorincident.entity.TimelineEntryType;
import com.icc.majorincident.itsm.MajorIncidentRecord;
import com.icc.majorincident.itsm.MajorIncidentStore;
import com.icc.majorincident.itsm.MajorIncidentStore.Declaration;
import com.icc.majorincident.itsm.MajorIncidentStore.PageResult;
import com.icc.majorincident.itsm.MajorIncidentStore.TimelineRecord;
import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The major incident logic when the major incidents live in ServiceNow (D48): ServiceNow holds it, Spring keeps the rules and the key. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MajorIncidentServiceTest {

    @Mock
    private MajorIncidentStore store;
    @Mock
    private MajorIncidentRefService refs;
    @Mock
    private MajorPeople people;
    @Mock
    private IncidentClient incidentClient;
    @Mock
    private AuditService auditService;

    private MajorIncidentService service;
    private final JwtClaims sai = new JwtClaims(3L, "sai@icc.com", Role.SUPPORT_ENGINEER, 2L, "sn-sai");

    @BeforeEach
    void setUp() {
        service = new MajorIncidentService(store, refs, people, incidentClient, auditService);
        MajorIncidentRef ref = ref(9L, "m1", "INC0010074");
        when(refs.byId(9L)).thenReturn(ref);
        when(refs.forRecord(any())).thenReturn(ref);
        when(refs.forRecords(anyList())).thenReturn(Map.of("m1", ref));
        when(store.find("m1")).thenReturn(Optional.of(record(MajorIncidentStatus.DECLARED, null)));
        when(store.timeline("m1")).thenReturn(List.of(
                new TimelineRecord(LocalDateTime.of(2026, 11, 29, 10, 0), "Sai Vivek", TimelineEntryType.STATUS_CHANGE, "Major incident declared for INC0010074"),
                new TimelineRecord(LocalDateTime.of(2026, 11, 29, 10, 5), "Ananya Iyer", TimelineEntryType.UPDATE, "Switch replaced")));
        when(incidentClient.ids(anyList())).thenReturn(List.of(new IncidentKey("m1", 74L)));
        when(people.idsOf(any())).thenReturn(Map.of("sn-sai", 3L));
        when(people.idByName("Sai Vivek")).thenReturn(3L);
        when(people.nameOf(3L)).thenReturn("Sai Vivek");
        when(people.snOf(3L)).thenReturn("sn-sai");
    }

    private static MajorIncidentRef ref(Long id, String sysId, String number) {
        MajorIncidentRef ref = new MajorIncidentRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    private static MajorIncidentRecord record(MajorIncidentStatus status, String commanderSn) {
        return new MajorIncidentRecord("m1", "INC0010074", "Core router down", "Building B is offline", "Nobody in B can work", status, 1,
                commanderSn, "sn-sai", LocalDateTime.of(2026, 11, 29, 10, 0), null, null);
    }

    private static IncidentDto incident(int priority, Long majorIncidentId, String sysId) {
        return new IncidentDto(74L, "INC0010074", "Core router down", priority, "NEW", majorIncidentId, sysId);
    }

    private static DeclareMajorIncidentRequest request() {
        return new DeclareMajorIncidentRequest(74L, " Building B is offline ", " Nobody in B can work ", 3L);
    }

    // ------------------------------------------------------------------ declare

    @Test
    void declare_asksServiceNow_linksTheIncident_andWritesTheFirstTimelineLine() {
        when(incidentClient.get(74L)).thenReturn(incident(1, null, "m1"));
        when(store.find("m1")).thenReturn(Optional.empty(), Optional.of(record(MajorIncidentStatus.DECLARED, "sn-sai")));
        when(store.declare(eq("m1"), any(), anyString())).thenReturn(record(MajorIncidentStatus.DECLARED, "sn-sai"));

        MajorIncidentResponse response = service.declare(request(), sai);

        ArgumentCaptor<Declaration> sent = ArgumentCaptor.forClass(Declaration.class);
        verify(store).declare(eq("m1"), sent.capture(), eq("Sai Vivek"));
        assertEquals("Building B is offline", sent.getValue().summary());
        assertEquals("Nobody in B can work", sent.getValue().impactSummary());
        assertEquals("sn-sai", sent.getValue().proposedBySn());
        assertEquals("sn-sai", sent.getValue().commanderSn());
        verify(incidentClient).linkMajorIncident(eq(74L), any());
        verify(store).addTimeline("m1", "Sai Vivek", TimelineEntryType.STATUS_CHANGE, "Major incident declared for INC0010074");
        verify(auditService).record(eq(3L), eq("MAJOR_INCIDENT_DECLARED"), eq("MAJOR_INCIDENT"), eq(9L), anyString());
        assertEquals(9L, response.id());
        assertEquals(74L, response.incidentId());
        assertEquals(3L, response.commanderId());
        assertEquals(MajorIncidentStatus.DECLARED, response.status());
    }

    @Test
    void declare_ofAnIncidentThatIsNotPriority1_isRefused_andNothingIsSent() {
        when(incidentClient.get(74L)).thenReturn(incident(4, null, "m1"));

        ConflictException e = assertThrows(ConflictException.class, () -> service.declare(request(), sai));

        assertEquals("Only a priority 1 incident can be escalated. INC0010074 has priority 4", e.getMessage());
        verify(store, never()).declare(anyString(), any(), anyString());
    }

    @Test
    void declare_twice_isRefused_whetherICCKnowsTheLinkOrServiceNowKnowsTheState() {
        when(incidentClient.get(74L)).thenReturn(incident(1, 9L, "m1"));
        assertThrows(ConflictException.class, () -> service.declare(request(), sai));

        when(incidentClient.get(74L)).thenReturn(incident(1, null, "m1"));
        when(store.find("m1")).thenReturn(Optional.of(record(MajorIncidentStatus.DECLARED, null)));
        assertThrows(ConflictException.class, () -> service.declare(request(), sai));
        verify(store, never()).declare(anyString(), any(), anyString());
    }

    @Test
    void declare_ofAnIncidentThatIsNotInServiceNow_isRefused() {
        when(incidentClient.get(74L)).thenReturn(incident(1, null, null));

        assertThrows(ConflictException.class, () -> service.declare(request(), sai));
    }

    @Test
    void declare_ofAnIncidentThatDoesNotExist_isNotFound() {
        when(incidentClient.get(74L)).thenThrow(mock(FeignException.NotFound.class));

        assertThrows(NotFoundException.class, () -> service.declare(request(), sai));
    }

    // ------------------------------------------------------------------ read

    @Test
    void get_returnsTheMajorIncidentWithItsTimeline_numberedByPlace() {
        MajorIncidentDetailResponse detail = service.get(9L);

        assertEquals("Building B is offline", detail.majorIncident().summary());
        assertEquals(2, detail.timeline().size());
        assertEquals(1L, detail.timeline().get(0).id());
        assertEquals(TimelineEntryType.UPDATE, detail.timeline().get(1).entryType());
        assertEquals("Switch replaced", detail.timeline().get(1).text());
    }

    @Test
    void aMajorIncidentThatServiceNowNoLongerAccepts_isNotFound() {
        when(store.find("m1")).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.get(9L));
    }

    @Test
    void list_mapsThePeopleAndTheIncident_andAMajorIncidentWithoutACommanderHasNone() {
        when(store.list(any(), eq(0), eq(20))).thenReturn(new PageResult(List.of(record(MajorIncidentStatus.MITIGATING, null)), 1));

        PageResponse<MajorIncidentResponse> page = service.list("mitigating", 0, 20);

        MajorIncidentResponse first = page.items().get(0);
        assertEquals(9L, first.id());
        assertEquals(74L, first.incidentId());
        assertNull(first.commanderId());
        assertEquals(3L, first.declaredById());
        assertEquals(MajorIncidentStatus.MITIGATING, first.status());
    }

    @Test
    void stats_areCountedByServiceNow_andActiveMeansDeclaredOrMitigating() {
        when(store.countByStatus()).thenReturn(Map.of(MajorIncidentStatus.DECLARED, 2L, MajorIncidentStatus.MITIGATING, 1L, MajorIncidentStatus.CLOSED, 4L));

        MajorIncidentStatsResponse stats = service.stats();

        assertEquals(7, stats.total());
        assertEquals(3, stats.active());
        assertEquals(2L, stats.byStatus().get("DECLARED"));
    }

    // ------------------------------------------------------------------ the war room and the status

    @Test
    void addTimelineEntry_writesAMarkedWorkNote_andAClosedMajorIncidentTakesNone() {
        service.addTimelineEntry(9L, " Switch replaced ", sai);
        verify(store).addTimeline("m1", "Sai Vivek", TimelineEntryType.UPDATE, "Switch replaced");

        when(store.find("m1")).thenReturn(Optional.of(record(MajorIncidentStatus.CLOSED, null)));
        assertThrows(ConflictException.class, () -> service.addTimelineEntry(9L, "too late", sai));
    }

    @Test
    void changeStatus_toMitigating_startsTheIncidentWithTheCommander() {
        when(store.find("m1")).thenReturn(Optional.of(record(MajorIncidentStatus.DECLARED, "sn-ananya")));

        service.changeStatus(9L, MajorIncidentStatus.MITIGATING, null, sai);

        verify(incidentClient).move(74L, new MoveRequest("IN_PROGRESS", "sn-ananya", null));
        verify(store).addTimeline("m1", "Sai Vivek", TimelineEntryType.STATUS_CHANGE, "Status changed from DECLARED to MITIGATING");
        verify(auditService).record(eq(3L), eq("MAJOR_INCIDENT_STATUS_CHANGED"), eq("MAJOR_INCIDENT"), eq(9L), eq("DECLARED to MITIGATING"));
    }

    @Test
    void changeStatus_toMitigating_withoutANotedCommander_makesTheCallerTheCommander() {
        service.changeStatus(9L, MajorIncidentStatus.MITIGATING, null, sai);

        verify(incidentClient).move(74L, new MoveRequest("IN_PROGRESS", "sn-sai", null));
    }

    @Test
    void changeStatus_toResolved_sendsTheNotes_andToClosed_closesTheIncident() {
        when(store.find("m1")).thenReturn(Optional.of(record(MajorIncidentStatus.MITIGATING, "sn-sai")));
        service.changeStatus(9L, MajorIncidentStatus.RESOLVED, "Switch replaced, links up", sai);
        verify(incidentClient).move(74L, new MoveRequest("RESOLVED", null, "Switch replaced, links up"));

        when(store.find("m1")).thenReturn(Optional.of(record(MajorIncidentStatus.RESOLVED, "sn-sai")));
        service.changeStatus(9L, MajorIncidentStatus.CLOSED, null, sai);
        verify(incidentClient).move(74L, new MoveRequest("CLOSED", null, null));
        // the line goes first: a Closed incident takes no more notes
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(store, incidentClient);
        order.verify(store).addTimeline("m1", "Sai Vivek", TimelineEntryType.STATUS_CHANGE, "Status changed from RESOLVED to CLOSED");
        order.verify(incidentClient).move(74L, new MoveRequest("CLOSED", null, null));
    }

    @Test
    void changeStatus_cannotSkipAStatus_andNothingIsMoved() {
        ConflictException e = assertThrows(ConflictException.class, () -> service.changeStatus(9L, MajorIncidentStatus.RESOLVED, null, sai));

        assertEquals("Major incident 9 is DECLARED. The only allowed next status is MITIGATING", e.getMessage());
        verify(incidentClient, never()).move(any(), any());
        verify(store, never()).addTimeline(anyString(), anyString(), eq(TimelineEntryType.STATUS_CHANGE), anyString());
    }

    @Test
    void whenTheIncidentRefusesTheMove_itsReasonComesBack_andTheRefusalIsWrittenInTheTimeline() {
        FeignException refused = mock(FeignException.class);
        when(refused.status()).thenReturn(409);
        when(refused.contentUTF8()).thenReturn("{\"status\":409,\"code\":\"CONFLICT\",\"message\":\"Incident INC0010074 is CLOSED\"}");
        when(incidentClient.move(any(), any())).thenThrow(refused);

        ConflictException e = assertThrows(ConflictException.class, () -> service.changeStatus(9L, MajorIncidentStatus.MITIGATING, null, sai));

        assertEquals("Incident INC0010074 is CLOSED", e.getMessage());
        verify(store).addTimeline("m1", "Sai Vivek", TimelineEntryType.STATUS_CHANGE, "The change to MITIGATING was refused: Incident INC0010074 is CLOSED");
        verify(auditService, never()).record(any(), eq("MAJOR_INCIDENT_STATUS_CHANGED"), any(), any(), any());
    }

    @Test
    void getInternal_givesTheOthersWhatTheyNeed() {
        var internal = service.getInternal(9L);

        assertEquals(9L, internal.id());
        assertEquals(74L, internal.incidentId());
        assertEquals("DECLARED", internal.status());
    }
}
