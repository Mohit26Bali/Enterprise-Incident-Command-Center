package com.icc.incident.service;

import com.icc.common.audit.AuditService;
import com.icc.common.error.BadRequestException;
import com.icc.common.error.ConflictException;
import com.icc.common.error.ForbiddenException;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import com.icc.common.page.PageResponse;
import com.icc.incident.client.AssignmentClient;
import com.icc.incident.client.AssignmentClient.ResolveResponse;
import com.icc.incident.client.AssignmentClient.TeamDto;
import com.icc.incident.dto.AddCommentRequest;
import com.icc.incident.dto.CreateIncidentRequest;
import com.icc.incident.dto.HoldRequest;
import com.icc.incident.dto.IncidentDetailResponse;
import com.icc.incident.dto.IncidentResponse;
import com.icc.incident.dto.MajorIncidentMoveRequest;
import com.icc.incident.dto.ProblemClosedRequest;
import com.icc.incident.dto.ReopenRequest;
import com.icc.incident.dto.ResolveRequest;
import com.icc.incident.dto.UpdateIncidentRequest;
import com.icc.incident.entity.CommentType;
import com.icc.incident.entity.HoldReason;
import com.icc.incident.entity.IncidentRef;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.exception.ServiceNowUnavailableException;
import com.icc.incident.itsm.IncidentRecord;
import com.icc.incident.itsm.IncidentStore;
import com.icc.incident.itsm.IncidentStore.CommentRecord;
import com.icc.incident.itsm.IncidentStore.Filter;
import com.icc.incident.itsm.IncidentStore.IncidentEdit;
import com.icc.incident.itsm.IncidentStore.NewIncident;
import com.icc.incident.itsm.IncidentStore.PageResult;
import com.icc.incident.itsm.IncidentStore.Transition;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import feign.FeignException;
import feign.Request;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The incident logic with the incident in ServiceNow, everything around it replaced by mocks (D44). */
@ExtendWith(MockitoExtension.class)
class ServiceNowIncidentServiceTest {

    @Mock
    private IncidentStore store;
    @Mock
    private IncidentRefService refs;
    @Mock
    private PeopleDirectory people;
    @Mock
    private AssignmentClient assignmentClient;
    @Mock
    private AuditService auditService;
    @Mock
    private IncidentEventBroadcaster events;

    private ServiceNowIncidentService service;

    private final JwtClaims employee = new JwtClaims(6L, "ananya@icc.com", Role.EMPLOYEE, null, "sn-ananya");
    private final JwtClaims otherEmployee = new JwtClaims(7L, "rohan@icc.com", Role.EMPLOYEE, null, "sn-rohan");
    private final JwtClaims engineer = new JwtClaims(3L, "sai@icc.com", Role.SUPPORT_ENGINEER, 2L, "sn-sai");
    private final JwtClaims otherTeamEngineer = new JwtClaims(4L, "sachin@icc.com", Role.SUPPORT_ENGINEER, 3L, "sn-sachin");
    private final JwtClaims admin = new JwtClaims(1L, "mohit@icc.com", Role.ADMIN, null, "sn-mohit");

    @BeforeEach
    void setUp() {
        service = new ServiceNowIncidentService(store, refs, people, assignmentClient, auditService, events);
        lenient().when(people.teamId("Network")).thenReturn(2L);
        lenient().when(people.teamName(2L)).thenReturn("Network");
        lenient().when(people.nameOf(3L)).thenReturn("Sai Vivek");
        lenient().when(people.nameOf(6L)).thenReturn("Ananya Iyer");
        lenient().when(people.userIds(any())).thenReturn(Map.of("sn-ananya", 6L, "sn-sai", 3L));
        lenient().when(refs.byId(5L)).thenReturn(ref(5L, "s1", "INC0010007"));
    }

    private static IncidentRef ref(Long id, String sysId, String number) {
        IncidentRef ref = new IncidentRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    private static IncidentRecord incident(IncidentState state, String assignedToSn) {
        return new IncidentRecord("s1", "INC0010007", "VPN keeps dropping", "It drops every hour", "Network", "VPN", 3, 3, 4, state, null,
                "sn-ananya", assignedToSn, "Network", null, null, LocalDateTime.now(), LocalDateTime.now(), null, null);
    }

    /** ServiceNow holds this incident; a move answers with the incident in the state asked for. */
    private void given(IncidentRecord record) {
        when(store.find("s1")).thenReturn(Optional.of(record));
        lenient().when(store.transition(eq("s1"), any())).thenAnswer(invocation -> {
            Transition move = invocation.getArgument(1);
            return new IncidentRecord(record.sysId(), record.number(), record.shortDescription(), record.description(), record.category(),
                    record.subcategory(), record.impact(), record.urgency(), record.priority(), move.target(), move.holdReason(),
                    record.callerSn(), move.assigneeSn() == null ? record.assignedToSn() : move.assigneeSn(), record.teamName(),
                    move.resolutionCode(), move.resolutionNotes(), record.createdAt(), record.updatedAt(), null, null);
        });
    }

    private Transition moveSent() {
        ArgumentCaptor<Transition> move = ArgumentCaptor.forClass(Transition.class);
        verify(store).transition(eq("s1"), move.capture());
        return move.getValue();
    }

    // ------------------------------------------------------------------ report

    @Test
    void create_routesTheReportToTheTeamOfItsCategory_andWritesItToServiceNow() {
        when(assignmentClient.resolve("Network")).thenReturn(new ResolveResponse(2L));
        IncidentRecord created = incident(IncidentState.NEW, null);
        when(store.create(any(NewIncident.class))).thenReturn(created);
        when(refs.forRecord(created)).thenReturn(ref(5L, "s1", "INC0010007"));

        IncidentResponse response = service.create(new CreateIncidentRequest(" VPN keeps dropping ", " It drops ", "Network", "VPN", 3, 3), employee);

        ArgumentCaptor<NewIncident> sent = ArgumentCaptor.forClass(NewIncident.class);
        verify(store).create(sent.capture());
        assertEquals("VPN keeps dropping", sent.getValue().shortDescription());
        assertEquals("sn-ananya", sent.getValue().callerSn());
        assertEquals("Network", sent.getValue().teamName());
        assertEquals(5L, response.id());
        assertEquals("INC0010007", response.number(), "the number is ServiceNow's");
        assertEquals(4, response.priority(), "the priority is ServiceNow's");
        assertEquals(6L, response.reporterId());
        assertEquals(2L, response.assignedTeamId());
        verify(auditService).record(eq(6L), eq("INCIDENT_CREATED"), eq("INCIDENT"), eq(5L), anyString());
    }

    @Test
    void create_withALoginNotLinkedToServiceNow_isForbidden_andNothingIsWritten() {
        JwtClaims noSn = new JwtClaims(6L, "ananya@icc.com", Role.EMPLOYEE, null);

        assertThrows(ForbiddenException.class, () -> service.create(new CreateIncidentRequest("a", "b", "Network", "VPN", 3, 3), noSn));

        verify(store, never()).create(any());
    }

    @Test
    void create_withAnUnknownCategory_isRejected() {
        assertThrows(BadRequestException.class, () -> service.create(new CreateIncidentRequest("a", "b", "Cafeteria", null, 3, 3), employee));

        verify(store, never()).create(any());
    }

    @Test
    void create_whenNoTeamHandlesTheCategory_isRejected() {
        FeignException.NotFound notFound = new FeignException.NotFound("no", Request.create(Request.HttpMethod.GET, "/x", Map.of(), null, StandardCharsets.UTF_8, null), null, null);
        when(assignmentClient.resolve("Network")).thenThrow(notFound);

        assertThrows(BadRequestException.class, () -> service.create(new CreateIncidentRequest("a", "b", "Network", "VPN", 3, 3), employee));
    }

    // ------------------------------------------------------------------ lists and reading

    @Test
    void list_anEmployeeMayOnlyListTheirOwn() {
        assertThrows(ForbiddenException.class, () -> service.list("all", null, null, 0, 20, employee));
        assertThrows(ForbiddenException.class, () -> service.list("assigned", null, null, 0, 20, employee));
    }

    @Test
    void list_mine_asksServiceNowForTheCallersIncidents_andKeepsTheTotal() {
        IncidentRecord one = incident(IncidentState.NEW, null);
        when(store.list(any(Filter.class), eq(0), eq(20))).thenReturn(new PageResult(List.of(one), 41));
        when(refs.forRecords(List.of(one))).thenReturn(Map.of("s1", ref(5L, "s1", "INC0010007")));

        PageResponse<IncidentResponse> page = service.list("mine", "new", "vpn", 0, 20, employee);

        ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
        verify(store).list(filter.capture(), eq(0), eq(20));
        assertEquals("sn-ananya", filter.getValue().callerSn());
        assertEquals(IncidentState.NEW, filter.getValue().state());
        assertEquals("vpn", filter.getValue().text());
        assertEquals(41L, page.total());
        assertEquals(5L, page.items().get(0).id());
    }

    @Test
    void list_assigned_usesMyServiceNowIdAndMyTeam() {
        when(store.list(any(Filter.class), eq(0), eq(20))).thenReturn(new PageResult(List.of(), 0));

        service.list("assigned", null, null, 0, 20, engineer);

        ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
        verify(store).list(filter.capture(), eq(0), eq(20));
        assertEquals("sn-sai", filter.getValue().assigneeSn());
        assertEquals("Network", filter.getValue().teamName());
    }

    @Test
    void list_withAnUnknownState_isRejected() {
        assertThrows(BadRequestException.class, () -> service.list("mine", "sleeping", null, 0, 20, employee));
    }

    @Test
    void get_anEmployeeSeesTheirOwnIncident_withoutTheWorkNotes() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        when(store.comments("s1")).thenReturn(List.of(
                new CommentRecord(LocalDateTime.now().minusHours(2), "Sai Vivek", false, "Please send a screenshot"),
                new CommentRecord(LocalDateTime.now().minusHours(1), "Sai Vivek", true, "Checking the uplink")));

        IncidentDetailResponse detail = service.get(5L, employee);

        assertEquals(1, detail.comments().size());
        assertEquals(CommentType.COMMENT, detail.comments().get(0).type());
    }

    @Test
    void get_anEngineerSeesTheWorkNotesToo() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        when(store.comments("s1")).thenReturn(List.of(
                new CommentRecord(LocalDateTime.now().minusHours(2), "Sai Vivek", false, "a"),
                new CommentRecord(LocalDateTime.now().minusHours(1), "Sai Vivek", true, "b")));

        assertEquals(2, service.get(5L, engineer).comments().size());
    }

    @Test
    void get_anotherEmployeesIncident_isNotFound() {
        given(incident(IncidentState.NEW, null));

        assertThrows(NotFoundException.class, () -> service.get(5L, otherEmployee));
    }

    @Test
    void get_anIncidentServiceNowDoesNotHaveAnyMore_isNotFound() {
        when(store.find("s1")).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.get(5L, admin));
    }

    // ------------------------------------------------------------------ edit and comment

    @Test
    void update_ofAnIncidentThatIsNotOpen_isRefused() {
        given(incident(IncidentState.RESOLVED, "sn-sai"));

        assertThrows(ConflictException.class, () -> service.update(5L, new UpdateIncidentRequest(null, null, 1, null, null), engineer));

        verify(store, never()).edit(anyString(), any());
    }

    @Test
    void update_sendsOnlyWhatChanged_andAnOldSubcategoryThatNoLongerFitsIsCleared() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        when(store.edit(eq("s1"), any(IncidentEdit.class))).thenReturn(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        service.update(5L, new UpdateIncidentRequest("Hardware", null, 1, null, " New text "), engineer);

        ArgumentCaptor<IncidentEdit> edit = ArgumentCaptor.forClass(IncidentEdit.class);
        verify(store).edit(eq("s1"), edit.capture());
        assertEquals("Hardware", edit.getValue().category());
        assertEquals("", edit.getValue().subcategory(), "VPN does not belong to Hardware, so it is cleared");
        assertEquals(1, edit.getValue().impact());
        assertNull(edit.getValue().urgency());
        assertEquals("New text", edit.getValue().description());
    }

    @Test
    void addComment_onAClosedIncident_isRejected_closedIsFinal() {
        given(incident(IncidentState.CLOSED, "sn-sai"));

        assertThrows(ConflictException.class, () -> service.addComment(5L, new AddCommentRequest(CommentType.COMMENT, "late"), engineer));

        verify(store, never()).addComment(anyString(), any(), anyBoolean(), anyString());
    }

    private static boolean anyBoolean() {
        return org.mockito.ArgumentMatchers.anyBoolean();
    }

    @Test
    void addComment_byAnEmployee_asAWorkNote_isForbidden() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        assertThrows(ForbiddenException.class, () -> service.addComment(5L, new AddCommentRequest(CommentType.WORK_NOTE, "x"), employee));
    }

    @Test
    void addComment_isWrittenWithTheNameOfThePerson() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        when(store.comments("s1")).thenReturn(List.of(new CommentRecord(LocalDateTime.now(), "Sai Vivek", true, "Replacing the cable")));

        var response = service.addComment(5L, new AddCommentRequest(CommentType.WORK_NOTE, " Replacing the cable "), engineer);

        verify(store).addComment("s1", "Sai Vivek", true, "Replacing the cable");
        assertEquals("Replacing the cable", response.body());
        assertEquals(3L, response.authorId());
    }

    // ------------------------------------------------------------------ the moves

    @Test
    void accept_putsTheEngineerOnIt_andMovesItToInProgress() {
        given(incident(IncidentState.NEW, null));

        IncidentResponse response = service.accept(5L, engineer);

        Transition move = moveSent();
        assertEquals(IncidentState.IN_PROGRESS, move.target());
        assertEquals("sn-sai", move.assigneeSn());
        assertEquals(IncidentState.IN_PROGRESS, response.state());
        verify(auditService).record(eq(3L), eq("INCIDENT_ACCEPTED"), eq("INCIDENT"), eq(5L), isNull());
    }

    @Test
    void aChangeMadeInIcc_isAnnouncedAtOnce_toTheOpenScreens() {
        given(incident(IncidentState.NEW, null));

        service.accept(5L, engineer);

        ArgumentCaptor<com.icc.incident.dto.IncidentChangedEvent> event = ArgumentCaptor.forClass(com.icc.incident.dto.IncidentChangedEvent.class);
        verify(events).publish(event.capture(), eq("sn-ananya"));
        assertEquals(5L, event.getValue().id());
        assertEquals("INC0010007", event.getValue().number());
        assertEquals("IN_PROGRESS", event.getValue().state());
    }

    @Test
    void accept_byAnEngineerOfAnotherTeam_isForbidden() {
        given(incident(IncidentState.NEW, null));

        assertThrows(ForbiddenException.class, () -> service.accept(5L, otherTeamEngineer));

        verify(store, never()).transition(anyString(), any());
    }

    @Test
    void accept_ofAnIncidentSomebodyHasAlreadyAccepted_isAConflict_andDoesNotTakeItOver() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        assertThrows(ConflictException.class, () -> service.accept(5L, engineer));

        verify(store, never()).transition(anyString(), any());
    }

    @Test
    void hold_waitingForTheCaller_needsAComment_thatTheCallerCanSee() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        assertThrows(BadRequestException.class, () -> service.hold(5L, new HoldRequest(HoldReason.AWAITING_CALLER, " "), engineer));
        verify(store, never()).transition(anyString(), any());

        service.hold(5L, new HoldRequest(HoldReason.AWAITING_CALLER, "Please send a screenshot"), engineer);

        Transition move = moveSent();
        assertEquals(IncidentState.ON_HOLD, move.target());
        assertEquals(HoldReason.AWAITING_CALLER, move.holdReason());
        assertEquals(false, move.commentIsWorkNote());
        assertEquals("Please send a screenshot", move.comment());
    }

    @Test
    void hold_forAnotherReason_keepsTheNoteInternal() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        service.hold(5L, new HoldRequest(HoldReason.AWAITING_VENDOR, "Waiting for the vendor ticket"), engineer);

        assertEquals(true, moveSent().commentIsWorkNote());
    }

    @Test
    void hold_onlyByTheEngineerWhoHasIt() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        assertThrows(ForbiddenException.class, () -> service.hold(5L, new HoldRequest(HoldReason.AWAITING_VENDOR, null), otherTeamEngineer));
    }

    @Test
    void resume_movesBackToInProgress() {
        given(incident(IncidentState.ON_HOLD, "sn-sai"));

        service.resume(5L, engineer);

        assertEquals(IncidentState.IN_PROGRESS, moveSent().target());
    }

    @Test
    void resolve_needsOneOfTheFixedCodes_andOnlyTheEngineerWhoAcceptedIt() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        assertThrows(ForbiddenException.class, () -> service.resolve(5L, new ResolveRequest("Solution provided", "x"), otherTeamEngineer));
        assertThrows(BadRequestException.class, () -> service.resolve(5L, new ResolveRequest("Fixed", "x"), engineer));
        verify(store, never()).transition(anyString(), any());

        service.resolve(5L, new ResolveRequest("Solution provided", " Replaced the profile "), engineer);

        Transition move = moveSent();
        assertEquals(IncidentState.RESOLVED, move.target());
        assertEquals("Solution provided", move.resolutionCode());
        assertEquals("Replaced the profile", move.resolutionNotes());
    }

    @Test
    void close_byAnEngineerOfTheOwningTeam_fromResolved() {
        given(incident(IncidentState.RESOLVED, "sn-sai"));

        service.close(5L, engineer);

        assertEquals(IncidentState.CLOSED, moveSent().target());
    }

    @Test
    void close_ofAnIncidentThatIsNotResolved_isAConflict() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        assertThrows(ConflictException.class, () -> service.close(5L, engineer));
    }

    @Test
    void cancel_byTheOwningTeam_onlyWhileOpen() {
        given(incident(IncidentState.NEW, null));
        service.cancel(5L, engineer);
        assertEquals(IncidentState.CANCELLED, moveSent().target());
    }

    @Test
    void cancel_ofAFinishedIncident_isAConflict_andOfAnotherTeamsIncidentForbidden() {
        given(incident(IncidentState.RESOLVED, "sn-sai"));
        assertThrows(ConflictException.class, () -> service.cancel(5L, engineer));

        given(incident(IncidentState.NEW, null));
        assertThrows(ForbiddenException.class, () -> service.cancel(5L, otherTeamEngineer));
    }

    @Test
    void reopen_goesBackToTheEngineerWhoHadIt_withTheReasonAsAComment() {
        given(incident(IncidentState.RESOLVED, "sn-sai"));

        service.reopen(5L, new ReopenRequest(" It came back "), employee);

        Transition move = moveSent();
        assertEquals(IncidentState.IN_PROGRESS, move.target());
        assertEquals("Reopened: It came back", move.comment());
        assertEquals("Ananya Iyer", move.commentAuthor());
        assertEquals(false, move.commentIsWorkNote());
        assertNull(move.assigneeSn(), "the engineer who had it keeps it");
    }

    @Test
    void reopen_ofAnIncidentNobodyHad_goesBackToNew_withNobodyAssigned() {
        given(incident(IncidentState.RESOLVED, null));

        service.reopen(5L, new ReopenRequest("Wrong fix"), engineer);

        Transition move = moveSent();
        assertEquals(IncidentState.NEW, move.target());
        assertEquals("", move.assigneeSn());
    }

    @Test
    void reopen_ofAClosedIncident_isRefused_closedIsFinal() {
        given(incident(IncidentState.CLOSED, "sn-sai"));

        ConflictException e = assertThrows(ConflictException.class, () -> service.reopen(5L, new ReopenRequest("x"), engineer));

        assertTrue(e.getMessage().contains("final"));
        verify(store, never()).transition(anyString(), any());
    }

    @Test
    void reopen_byAnotherEmployee_isNotFound_andByAnEngineerOfAnotherTeam_isForbidden() {
        given(incident(IncidentState.RESOLVED, "sn-sai"));

        assertThrows(NotFoundException.class, () -> service.reopen(5L, new ReopenRequest("x"), otherEmployee));
        assertThrows(ForbiddenException.class, () -> service.reopen(5L, new ReopenRequest("x"), otherTeamEngineer));
    }

    @Test
    void reassign_sendsTheNewTeam_andTheTeamMustExist() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        when(assignmentClient.teams()).thenReturn(List.of(new TeamDto(2L, "Network", "n"), new TeamDto(3L, "Database", "d")));
        when(store.reassign("s1", "Database")).thenReturn(incident(IncidentState.NEW, null));

        IncidentResponse response = service.reassign(5L, 3L, engineer);

        assertEquals(IncidentState.NEW, response.state());
        assertThrows(BadRequestException.class, () -> service.reassign(5L, 99L, engineer));
    }

    // ------------------------------------------------------------------ for the other services

    @Test
    void getInternal_answersWithTheIdTheyKnow_andTheMajorIncidentLink() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        IncidentRef linked = ref(5L, "s1", "INC0010007");
        linked.setMajorIncidentId(24L);
        when(refs.byId(5L)).thenReturn(linked);

        var internal = service.getInternal(5L);

        assertEquals(5L, internal.id());
        assertEquals("INC0010007", internal.number());
        assertEquals("IN_PROGRESS", internal.state());
        assertEquals(24L, internal.majorIncidentId());
    }

    @Test
    void problemClosed_wakesAnIncidentThatWasOnHold_andAddsTheCloseNotes() {
        given(incident(IncidentState.ON_HOLD, "sn-sai"));

        service.problemClosed(5L, new ProblemClosedRequest("PRB0000032", "Router replaced"), admin);

        Transition move = moveSent();
        assertEquals(IncidentState.IN_PROGRESS, move.target());
        assertTrue(move.comment().contains("PRB0000032"));
        assertTrue(move.comment().contains("Router replaced"));
        assertEquals(true, move.commentIsWorkNote());
    }

    @Test
    void problemClosed_onAFinishedIncident_changesNothing() {
        given(incident(IncidentState.CLOSED, "sn-sai"));

        service.problemClosed(5L, new ProblemClosedRequest("PRB0000032", "x"), admin);

        verify(store, never()).transition(anyString(), any());
        verify(store, never()).addComment(anyString(), any(), anyBoolean(), anyString());
    }

    @Test
    void moveForMajorIncident_startsANewIncident_withTheCommanderAsAssignee() {
        given(incident(IncidentState.NEW, null));

        service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("IN_PROGRESS", "sn-ananya", null), admin);

        Transition move = moveSent();
        assertEquals(IncidentState.IN_PROGRESS, move.target());
        assertEquals("sn-ananya", move.assigneeSn());
    }

    @Test
    void moveForMajorIncident_withoutACommander_makesTheCallerTheAssignee() {
        given(incident(IncidentState.NEW, null));

        service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("IN_PROGRESS", null, null), admin);

        assertEquals("sn-mohit", moveSent().assigneeSn());
    }

    @Test
    void moveForMajorIncident_resolves_withTheCodeSolutionProvided_andTheNotes() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("RESOLVED", null, " Switch replaced "), admin);

        Transition move = moveSent();
        assertEquals(IncidentState.RESOLVED, move.target());
        assertEquals("Solution provided", move.resolutionCode());
        assertEquals("Switch replaced", move.resolutionNotes());
    }

    @Test
    void moveForMajorIncident_resolvesWithADefaultNote_whenNoneIsGiven() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));

        service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("RESOLVED", null, "  "), admin);

        assertEquals("The major incident was resolved", moveSent().resolutionNotes());
    }

    @Test
    void moveForMajorIncident_closesOnlyAResolvedIncident() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        assertThrows(ConflictException.class, () -> service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("CLOSED", null, null), admin));
        verify(store, never()).transition(anyString(), any());

        given(incident(IncidentState.RESOLVED, "sn-sai"));
        service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("CLOSED", null, null), admin);
        assertEquals(IncidentState.CLOSED, moveSent().target());
    }

    @Test
    void moveForMajorIncident_refusesTheMovesThatDoNotFit() {
        given(incident(IncidentState.RESOLVED, "sn-sai"));
        assertThrows(ConflictException.class, () -> service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("IN_PROGRESS", null, null), admin));
        assertThrows(ConflictException.class, () -> service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("RESOLVED", null, "x"), admin));
        assertThrows(BadRequestException.class, () -> service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("ON_HOLD", null, null), admin));
        assertThrows(BadRequestException.class, () -> service.moveForMajorIncident(5L, new MajorIncidentMoveRequest("FLYING", null, null), admin));
        verify(store, never()).transition(anyString(), any());
    }

    @Test
    void linkMajorIncident_isKeptInTheKeyTable_andAnIncidentHasAtMostOne() {
        IncidentRef linked = ref(5L, "s1", "INC0010007");
        when(refs.byId(5L)).thenReturn(linked);

        service.linkMajorIncident(5L, 24L, admin);
        verify(refs).link(linked, 24L);

        linked.setMajorIncidentId(24L);
        assertThrows(ConflictException.class, () -> service.linkMajorIncident(5L, 25L, admin));
    }

    // ------------------------------------------------------------------ when ServiceNow says no, or does not answer

    @Test
    void aRefusalOfServiceNow_isAConflict_withTheReasonOfTheRule() {
        given(incident(IncidentState.IN_PROGRESS, "sn-sai"));
        when(store.transition(eq("s1"), any())).thenThrow(new ServiceNowException(Kind.RULE_REFUSED, 403, "Only a New, In Progress or On Hold incident can be cancelled.", null));

        ConflictException e = assertThrows(ConflictException.class, () -> service.cancel(5L, engineer));

        assertEquals("Only a New, In Progress or On Hold incident can be cancelled.", e.getMessage());
    }

    @Test
    void whenServiceNowDoesNotAnswer_theAnswerIsServiceUnavailable() {
        when(store.find("s1")).thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null));

        assertThrows(ServiceNowUnavailableException.class, () -> service.get(5L, admin));
    }

    @Test
    void whenTheIntegrationUserIsRefused_itIsServiceUnavailable_notAWrongPasswordOfThePerson() {
        when(store.find("s1")).thenThrow(new ServiceNowException(Kind.UNAUTHORIZED, 401, "refused", null));

        assertThrows(ServiceNowUnavailableException.class, () -> service.get(5L, admin));
    }

    @Test
    void usingAMapForTheIds_isNotNeededWhenNobodyIsAssigned() {
        given(incident(IncidentState.NEW, null));
        when(people.userIds(any())).thenReturn(new HashMap<>(Map.of("sn-ananya", 6L)));

        IncidentResponse response = service.get(5L, admin).incident();

        assertNull(response.assignedToId());
        assertEquals(6L, response.reporterId());
    }
}
