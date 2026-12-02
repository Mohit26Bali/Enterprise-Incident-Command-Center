package com.icc.rca.service;

import com.icc.common.audit.AuditService;
import com.icc.common.error.BadRequestException;
import com.icc.common.error.ConflictException;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import com.icc.common.page.PageResponse;
import com.icc.rca.client.IncidentClient;
import com.icc.rca.client.MajorIncidentClient;
import com.icc.rca.dto.AcceptRiskRequest;
import com.icc.rca.dto.AddActionRequest;
import com.icc.rca.dto.AssessRequest;
import com.icc.rca.dto.CancelRequest;
import com.icc.rca.dto.CreateProblemRequest;
import com.icc.rca.dto.FixRequest;
import com.icc.rca.dto.MarkDuplicateRequest;
import com.icc.rca.dto.ProblemDetailResponse;
import com.icc.rca.dto.ProblemResponse;
import com.icc.rca.dto.ProblemStatsResponse;
import com.icc.rca.dto.UpdateProblemRequest;
import com.icc.rca.entity.ActionStatus;
import com.icc.rca.entity.CorrectiveAction;
import com.icc.rca.entity.ProblemAction;
import com.icc.rca.entity.ProblemIncident;
import com.icc.rca.entity.ProblemRef;
import com.icc.rca.entity.ProblemStatus;
import com.icc.rca.entity.ResolutionCode;
import com.icc.rca.exception.ServiceNowUnavailableException;
import com.icc.rca.itsm.ProblemRecord;
import com.icc.rca.itsm.ProblemStore;
import com.icc.rca.itsm.ProblemStore.ActionData;
import com.icc.rca.itsm.ProblemStore.NewProblem;
import com.icc.rca.mapper.ProblemMapper;
import com.icc.rca.repository.CorrectiveActionRepository;
import com.icc.rca.repository.ProblemIncidentRepository;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The problem logic when the problems live in ServiceNow (D44): ServiceNow decides, ICC passes its answer on. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProblemServiceTest {

    @Mock
    private ProblemStore store;
    @Mock
    private ProblemRefService refs;
    @Mock
    private ProblemPeople people;
    @Mock
    private CorrectiveActionRepository actionRepository;
    @Mock
    private ProblemIncidentRepository linkRepository;
    @Mock
    private IncidentClient incidentClient;
    @Mock
    private MajorIncidentClient majorIncidentClient;
    @Mock
    private AuditService auditService;

    private ProblemService service;
    private final JwtClaims admin = new JwtClaims(1L, "vinod.kumar", Role.ADMIN, null, "sn-vinod");

    @BeforeEach
    void setUp() {
        service = new ProblemService(store, refs, people, actionRepository, linkRepository, incidentClient,
                majorIncidentClient, new ProblemMapper(), auditService);
        ProblemRef ref = ref(7L, "p7", "PRB0040020");
        when(refs.byId(7L)).thenReturn(ref);
        when(refs.forRecord(any())).thenAnswer(i -> {
            ProblemRecord r = i.getArgument(0);
            return r.sysId().equals("p7") ? ref : ref(8L, r.sysId(), r.number());
        });
        when(store.find("p7")).thenReturn(Optional.of(record("p7", ProblemStatus.ROOT_CAUSE_ANALYSIS)));
        when(store.availableActions(any())).thenReturn(List.of(ProblemAction.FIX));
        when(people.idOf("sn-sai")).thenReturn(3L);
        when(people.idOf("sn-vinod")).thenReturn(1L);
        when(people.snOf(3L)).thenReturn("sn-sai");
        when(actionRepository.findByProblemIdOrderByIdAsc(any())).thenReturn(List.of());
    }

    private static ProblemRef ref(Long id, String sysId, String number) {
        ProblemRef ref = new ProblemRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    private static ProblemRecord record(String sysId, ProblemStatus status) {
        return new ProblemRecord(sysId, "PRB0040020", "Database out of memory", "It was down", status, 1, 2, 2, "sn-sai", "Memory leak",
                null, "Restart by hand", false, null, null, null, 0, LocalDateTime.of(2026, 11, 28, 10, 0), LocalDateTime.of(2026, 11, 28, 10, 30),
                null, null, "sn-vinod");
    }

    private static ProblemRecord closed(ResolutionCode code) {
        return new ProblemRecord("p7", "PRB0040020", "t", "d", ProblemStatus.CLOSED, 1, 2, 2, "sn-sai", "c", "f", null, false, code, "why", null, 0,
                LocalDateTime.now(), LocalDateTime.now(), null, LocalDateTime.now(), "sn-vinod");
    }

    // ------------------------------------------------------------------ create, list, get

    @Test
    void create_sendsTheCallerAsOpener_andKeepsICCsOwnDataOnTheKey() {
        ProblemRef newKey = ref(9L, "p9", "PRB0040030");
        when(store.create(any())).thenReturn(record("p9", ProblemStatus.ASSESS));
        org.mockito.Mockito.doReturn(newKey).when(refs).forRecord(any());
        when(store.availableActions("p9")).thenReturn(List.of(ProblemAction.CONFIRM));

        ProblemResponse response = service.create(new CreateProblemRequest("Database out of memory", " It was down ", List.of(4L, 4L, 5L), 24L, 1, 2, 3L), admin);

        ArgumentCaptor<NewProblem> sent = ArgumentCaptor.forClass(NewProblem.class);
        verify(store).create(sent.capture());
        assertEquals("sn-sai", sent.getValue().assignedToSn());
        assertEquals("sn-vinod", sent.getValue().openedBySn());
        assertEquals("It was down", sent.getValue().description());
        assertEquals(24L, newKey.getMajorIncidentId());
        verify(refs).save(newKey);
        verify(linkRepository, org.mockito.Mockito.times(2)).save(any(ProblemIncident.class));
        verify(auditService).record(eq(1L), eq("PROBLEM_CREATED"), eq("PROBLEM"), eq(9L), any());
        assertEquals(9L, response.id());
        assertEquals(List.of(ProblemAction.CONFIRM), response.availableActions());
    }

    @Test
    void create_withAnIncidentThatDoesNotExist_isNotFound_andNothingIsCreatedInServiceNow() {
        when(incidentClient.get(99L)).thenThrow(mock(FeignException.NotFound.class));

        assertThrows(NotFoundException.class,
                () -> service.create(new CreateProblemRequest("t", "d", List.of(99L), null, null, null, null), admin));
        verify(store, never()).create(any());
    }

    @Test
    void list_answersWithICCIds_andWithoutTheButtonsOfEachProblem() {
        when(store.list(any(), eq(0), eq(20))).thenReturn(new ProblemStore.PageResult(List.of(record("p7", ProblemStatus.NEW)), 41));
        when(refs.forRecords(any())).thenReturn(Map.of("p7", ref(7L, "p7", "PRB0040020")));
        when(people.idsOf(anyList())).thenReturn(Map.of("sn-sai", 3L, "sn-vinod", 1L));

        PageResponse<ProblemResponse> page = service.list("new", 0, 20);

        assertEquals(41, page.total());
        ProblemResponse first = page.items().get(0);
        assertEquals(7L, first.id());
        assertEquals(3L, first.assignedToId());
        assertEquals(1L, first.createdById());
        assertEquals(List.of(), first.availableActions());
        verify(store, never()).availableActions(any());
    }

    @Test
    void list_withAnUnknownStatus_isABadRequest() {
        assertThrows(BadRequestException.class, () -> service.list("sleeping", 0, 20));
    }

    @Test
    void get_returnsTheProblemFromServiceNow_withItsIncidentsAndCorrectiveActions() {
        when(linkRepository.findByKeyProblemId(7L)).thenReturn(List.of(new ProblemIncident(7L, 9L), new ProblemIncident(7L, 4L)));
        when(actionRepository.findByProblemIdOrderByIdAsc(7L))
                .thenReturn(List.of(new CorrectiveAction(7L, "Add memory", 3L, LocalDate.now().plusDays(3))));

        ProblemDetailResponse detail = service.get(7L);

        assertEquals("PRB0040020", detail.problem().number());
        assertEquals("Memory leak", detail.problem().rootCause());
        assertEquals(List.of(4L, 9L), detail.incidentIds());
        assertEquals(1, detail.actions().size());
        assertEquals(List.of(ProblemAction.FIX), detail.problem().availableActions());
    }

    @Test
    void aProblemThatServiceNowNoLongerHas_isNotFound() {
        when(store.find("p7")).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.get(7L));
    }

    // ------------------------------------------------------------------ what ServiceNow says

    @Test
    void whenServiceNowRefusesAButton_theReasonComesBackAsAConflict() {
        when(store.press(eq("p7"), eq(ProblemAction.CONFIRM), any()))
                .thenThrow(new ServiceNowException(Kind.RULE_REFUSED, 400, "CONFIRM is not allowed in New", null));

        ConflictException e = assertThrows(ConflictException.class, () -> service.confirm(7L, admin));

        assertEquals("CONFIRM is not allowed in New", e.getMessage());
        verify(auditService, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void whenServiceNowDoesNotAnswer_itIsA503() {
        when(store.find("p7")).thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "timeout", null));

        assertThrows(ServiceNowUnavailableException.class, () -> service.get(7L));
    }

    @Test
    void aButton_isPressedInServiceNow_andTheAuditLineSaysFromAndTo() {
        when(store.press(eq("p7"), eq(ProblemAction.CONFIRM), any())).thenReturn(record("p7", ProblemStatus.ROOT_CAUSE_ANALYSIS));

        service.confirm(7L, admin);

        verify(auditService).record(eq(1L), eq("PROBLEM_CONFIRM"), eq("PROBLEM"), eq(7L), eq("ROOT_CAUSE_ANALYSIS to ROOT_CAUSE_ANALYSIS"));
    }

    // ------------------------------------------------------------------ the buttons with something to send

    @Test
    void assess_withoutAnAssigneeAnywhere_isRefusedBeforeServiceNowIsAsked() {
        ProblemRecord unassigned = new ProblemRecord("p7", "PRB0040020", "t", "d", ProblemStatus.NEW, 3, 3, 5, null, null, null, null, false, null, null,
                null, 0, LocalDateTime.now(), LocalDateTime.now(), null, null, null);
        when(store.find("p7")).thenReturn(Optional.of(unassigned));

        assertThrows(ConflictException.class, () -> service.assess(7L, new AssessRequest(null), admin));
        verify(store, never()).press(any(), any(), any());
    }

    @Test
    void assess_sendsTheServiceNowIdOfTheAssignee() {
        when(store.press(eq("p7"), eq(ProblemAction.ASSESS), any())).thenReturn(record("p7", ProblemStatus.ASSESS));

        service.assess(7L, new AssessRequest(3L), admin);

        ArgumentCaptor<ActionData> data = ArgumentCaptor.forClass(ActionData.class);
        verify(store).press(eq("p7"), eq(ProblemAction.ASSESS), data.capture());
        assertEquals("sn-sai", data.getValue().assignedToSn());
    }

    @Test
    void fix_needsBothNotes_andKeepsTheCategoryOnTheKey() {
        assertThrows(BadRequestException.class, () -> service.fix(7L, new FixRequest(" ", "Add memory", null, null), admin));
        verify(store, never()).press(any(), any(), any());

        when(store.press(eq("p7"), eq(ProblemAction.FIX), any())).thenReturn(record("p7", ProblemStatus.FIX_IN_PROGRESS));
        ProblemResponse response = service.fix(7L, new FixRequest("Memory leak", "Add memory", "Capacity", "Restart"), admin);

        assertEquals("Capacity", response.rootCauseCategory());
        verify(refs).save(any(ProblemRef.class));
    }

    @Test
    void cancel_needsAReason_andSendsIt() {
        assertThrows(BadRequestException.class, () -> service.cancel(7L, new CancelRequest("  "), admin));
        assertThrows(BadRequestException.class, () -> service.cancel(7L, null, admin));
        verify(store, never()).press(any(), any(), any());

        when(store.press(eq("p7"), eq(ProblemAction.CANCEL), any())).thenReturn(closed(ResolutionCode.CANCELED));
        service.cancel(7L, new CancelRequest("Raised by mistake"), admin);

        ArgumentCaptor<ActionData> data = ArgumentCaptor.forClass(ActionData.class);
        verify(store).press(eq("p7"), eq(ProblemAction.CANCEL), data.capture());
        assertEquals("Raised by mistake", data.getValue().reason());
    }

    @Test
    void whenAProblemEnds_theIncidentsItCoversAreTold_andAFailureDoesNotStopTheClosing() {
        when(linkRepository.findByKeyProblemId(7L)).thenReturn(List.of(new ProblemIncident(7L, 4L), new ProblemIncident(7L, 5L)));
        when(incidentClient.problemClosed(eq(4L), any())).thenReturn(null);
        when(incidentClient.problemClosed(eq(5L), any())).thenThrow(new RuntimeException("incident service is down"));
        when(store.press(eq("p7"), eq(ProblemAction.CANCEL), any())).thenReturn(closed(ResolutionCode.CANCELED));

        service.cancel(7L, new CancelRequest("Raised by mistake"), admin);

        ArgumentCaptor<IncidentClient.ProblemClosedBody> body = ArgumentCaptor.forClass(IncidentClient.ProblemClosedBody.class);
        verify(incidentClient).problemClosed(eq(4L), body.capture());
        assertEquals("PRB0040020", body.getValue().problemNumber());
        assertEquals("why", body.getValue().closeNotes());
        verify(auditService).record(eq(1L), eq("PROBLEM_CANCEL"), eq("PROBLEM"), eq(7L), org.mockito.ArgumentMatchers.contains("1 incident(s) told, 1 failed"));
    }

    @Test
    void aDuplicate_doesNotTellItsIncidents() {
        ProblemRef originalKey = ref(8L, "p8", "PRB0040021");
        when(refs.byId(8L)).thenReturn(originalKey);
        when(store.find("p8")).thenReturn(Optional.of(record("p8", ProblemStatus.ASSESS)));
        when(linkRepository.findByKeyProblemId(7L)).thenReturn(List.of(new ProblemIncident(7L, 4L)));
        when(store.press(eq("p7"), eq(ProblemAction.MARK_DUPLICATE), any())).thenReturn(closed(ResolutionCode.DUPLICATE));

        service.markDuplicate(7L, new MarkDuplicateRequest(8L), admin);

        verify(incidentClient, never()).problemClosed(any(), any());
    }

    @Test
    void whenAProblemEnds_itsOpenCorrectiveActionsAreMarkedDone() {
        CorrectiveAction open = new CorrectiveAction(7L, "Add memory", 3L, LocalDate.now().plusDays(3));
        when(actionRepository.findByProblemIdOrderByIdAsc(7L)).thenReturn(List.of(open));
        when(store.press(eq("p7"), eq(ProblemAction.CANCEL), any())).thenReturn(closed(ResolutionCode.CANCELED));

        service.cancel(7L, new CancelRequest("Raised by mistake"), admin);

        assertEquals(ActionStatus.DONE, open.getStatus());
        verify(actionRepository).save(open);
    }

    @Test
    void acceptRisk_needsAReason_andTheWorkaroundWhenItWasApplied() {
        assertThrows(BadRequestException.class, () -> service.acceptRisk(7L, new AcceptRiskRequest(false, null, " "), admin));
        verify(store, never()).press(any(), any(), any());

        ProblemRecord noWorkaround = new ProblemRecord("p7", "PRB0040020", "t", "d", ProblemStatus.ROOT_CAUSE_ANALYSIS, 3, 3, 5, "sn-sai", "c", null,
                null, false, null, null, null, 0, LocalDateTime.now(), LocalDateTime.now(), null, null, null);
        when(store.find("p7")).thenReturn(Optional.of(noWorkaround));
        assertThrows(ConflictException.class, () -> service.acceptRisk(7L, new AcceptRiskRequest(true, null, "Too costly"), admin));

        when(store.press(eq("p7"), eq(ProblemAction.ACCEPT_RISK), any())).thenReturn(closed(ResolutionCode.RISK_ACCEPTED));
        service.acceptRisk(7L, new AcceptRiskRequest(true, "Reboot weekly", "Too costly"), admin);

        ArgumentCaptor<ActionData> data = ArgumentCaptor.forClass(ActionData.class);
        verify(store).press(eq("p7"), eq(ProblemAction.ACCEPT_RISK), data.capture());
        assertEquals("Too costly", data.getValue().reason());
        assertEquals("Reboot weekly", data.getValue().workaround());
        assertEquals(Boolean.TRUE, data.getValue().workaroundApplied());
    }

    @Test
    void markDuplicate_checksTheOriginal_thenLinksTheIncidentsToIt() {
        assertThrows(BadRequestException.class, () -> service.markDuplicate(7L, new MarkDuplicateRequest(7L), admin));

        ProblemRef originalKey = ref(8L, "p8", "PRB0040021");
        when(refs.byId(8L)).thenReturn(originalKey);
        when(store.find("p8")).thenReturn(Optional.of(closed(ResolutionCode.DUPLICATE)));
        assertThrows(ConflictException.class, () -> service.markDuplicate(7L, new MarkDuplicateRequest(8L), admin));
        verify(store, never()).press(any(), any(), any());

        when(store.find("p8")).thenReturn(Optional.of(record("p8", ProblemStatus.ASSESS)));
        when(store.press(eq("p7"), eq(ProblemAction.MARK_DUPLICATE), any())).thenReturn(closed(ResolutionCode.DUPLICATE));

        when(linkRepository.findByKeyProblemId(8L)).thenReturn(List.of(new ProblemIncident(8L, 4L)));
        when(linkRepository.findByKeyProblemId(7L)).thenReturn(List.of(new ProblemIncident(7L, 4L), new ProblemIncident(7L, 9L)));

        service.markDuplicate(7L, new MarkDuplicateRequest(8L), admin);

        ArgumentCaptor<ActionData> data = ArgumentCaptor.forClass(ActionData.class);
        verify(store).press(eq("p7"), eq(ProblemAction.MARK_DUPLICATE), data.capture());
        assertEquals("p8", data.getValue().duplicateOfSn());
        ArgumentCaptor<ProblemIncident> linked = ArgumentCaptor.forClass(ProblemIncident.class);
        verify(linkRepository).save(linked.capture());
        assertEquals(9L, linked.getValue().getKey().incidentId());
        assertEquals(8L, linked.getValue().getKey().problemId());
    }

    // ------------------------------------------------------------------ edit, actions, stats

    @Test
    void aClosedProblem_cannotBeEdited_andGetsNoNewActions() {
        when(store.find("p7")).thenReturn(Optional.of(closed(ResolutionCode.CANCELED)));

        assertThrows(ConflictException.class, () -> service.update(7L, new UpdateProblemRequest(1, null, null, null, null, null, null), admin));
        assertThrows(ConflictException.class,
                () -> service.addAction(7L, new AddActionRequest("x", 3L, LocalDate.now().plusDays(1)), admin));
        verify(store, never()).edit(any(), any());
    }

    @Test
    void update_sendsOnlyWhatChanged_andNeverTheState() {
        when(store.edit(eq("p7"), any())).thenReturn(record("p7", ProblemStatus.ROOT_CAUSE_ANALYSIS));

        service.update(7L, new UpdateProblemRequest(2, null, 3L, null, "Add memory", "Capacity", null), admin);

        ArgumentCaptor<ProblemStore.ProblemEdit> edit = ArgumentCaptor.forClass(ProblemStore.ProblemEdit.class);
        verify(store).edit(eq("p7"), edit.capture());
        assertEquals(2, edit.getValue().impact());
        assertNull(edit.getValue().urgency());
        assertEquals("sn-sai", edit.getValue().assignedToSn());
        assertEquals("Add memory", edit.getValue().fixNotes());
        verify(refs).save(any(ProblemRef.class));
    }

    @Test
    void stats_areCountedByServiceNow_andTheOpenActionsByICC() {
        when(store.countByStatus()).thenReturn(Map.of(ProblemStatus.NEW, 2L, ProblemStatus.CLOSED, 3L));
        when(actionRepository.countByStatus(ActionStatus.OPEN)).thenReturn(4L);

        ProblemStatsResponse stats = service.stats();

        assertEquals(5, stats.total());
        assertEquals(2, stats.open());
        assertEquals(4, stats.openActions());
        assertEquals(2L, stats.byStatus().get("NEW"));
        assertTrue(!stats.byStatus().containsKey("ASSESS"));
    }

    @Test
    void stats_areRememberedForAFewSeconds_butAChangeOfICCShowsAtOnce() {
        when(store.countByStatus()).thenReturn(Map.of(ProblemStatus.NEW, 2L));
        when(store.press(eq("p7"), eq(ProblemAction.CONFIRM), any())).thenReturn(record("p7", ProblemStatus.ROOT_CAUSE_ANALYSIS));

        service.stats();
        service.stats();
        verify(store, org.mockito.Mockito.times(1)).countByStatus();

        service.confirm(7L, admin);
        service.stats();
        verify(store, org.mockito.Mockito.times(2)).countByStatus();
    }
}
