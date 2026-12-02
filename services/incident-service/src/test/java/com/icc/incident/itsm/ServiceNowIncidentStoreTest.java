package com.icc.incident.itsm;

import com.icc.incident.entity.HoldReason;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.itsm.IncidentStore.CommentRecord;
import com.icc.incident.itsm.IncidentStore.Filter;
import com.icc.incident.itsm.IncidentStore.IncidentEdit;
import com.icc.incident.itsm.IncidentStore.NewIncident;
import com.icc.incident.itsm.IncidentStore.PageResult;
import com.icc.incident.itsm.IncidentStore.Transition;
import com.icc.incident.repository.IncidentScope;
import com.icc.servicenow.QueryResult;
import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The incident in ServiceNow, with the client replaced by a mock: no live instance, no password (D9, D44). */
class ServiceNowIncidentStoreTest {

    private ServiceNowClient client;
    private ServiceNowIncidentStore store;

    @BeforeEach
    void setUp() {
        client = mock(ServiceNowClient.class);
        store = new ServiceNowIncidentStore(client, "_eicc", "America/Los_Angeles");
        when(client.findOne("sys_user_group", "name", "Network_eicc")).thenReturn(Optional.of(Map.of("sys_id", "g-net")));
        when(client.findOne("sys_user_group", "name", "Database_eicc")).thenReturn(Optional.of(Map.of("sys_id", "g-db")));
    }

    private static Map<String, Object> ref(String value, String display) {
        return Map.of("value", value, "display_value", display);
    }

    /** One incident row, the way ServiceNow answers with display values; the given pairs replace the defaults. */
    private static Map<String, Object> row(Object... overrides) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sys_id", ref("s1", "s1"));
        row.put("number", ref("INC0010007", "INC0010007"));
        row.put("short_description", ref("VPN keeps dropping", "VPN keeps dropping"));
        row.put("description", ref("It drops every hour", "It drops every hour"));
        row.put("category", ref("network", "Network"));
        row.put("subcategory", ref("vpn", "VPN"));
        row.put("impact", ref("3", "3 - Low"));
        row.put("urgency", ref("3", "3 - Low"));
        row.put("priority", ref("4", "4 - Low"));
        row.put("state", ref("2", "In Progress"));
        row.put("hold_reason", ref("", ""));
        row.put("caller_id", ref("u-ananya", "Ananya Iyer"));
        row.put("assigned_to", ref("u-sai", "Sai Vivek"));
        row.put("assignment_group", ref("g-net", "Network_eicc"));
        row.put("close_code", ref("", ""));
        row.put("close_notes", ref("", ""));
        row.put("opened_at", ref("2026-11-27 19:22:22", "2026-11-27 11:22:22"));
        row.put("sys_created_on", ref("2026-11-27 19:22:22", "2026-11-27 11:22:22"));
        row.put("sys_updated_on", ref("2026-11-27 19:30:00", "2026-11-27 11:30:00"));
        row.put("resolved_at", ref("", ""));
        row.put("closed_at", ref("", ""));
        for (int i = 0; i < overrides.length; i += 2) {
            row.put((String) overrides[i], overrides[i + 1]);
        }
        return row;
    }

    private void incidentIs(Map<String, Object>... rows) {
        var stub = when(client.getById(eq("incident"), eq("s1"), anyString()));
        var chained = stub.thenReturn(Optional.of(rows[0]));
        for (int i = 1; i < rows.length; i++) {
            chained = chained.thenReturn(Optional.of(rows[i]));
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> updatesSent() {
        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(client, org.mockito.Mockito.atLeast(0)).update(eq("incident"), eq("s1"), fields.capture());
        return fields.getAllValues();
    }

    // ------------------------------------------------------------------ reading

    @Test
    void find_turnsTheRowIntoOurIncident() {
        incidentIs(row());

        IncidentRecord incident = store.find("s1").orElseThrow();

        assertEquals("INC0010007", incident.number());
        assertEquals("Network", incident.category());
        assertEquals("VPN", incident.subcategory());
        assertEquals(3, incident.impact());
        assertEquals(4, incident.priority());
        assertEquals(IncidentState.IN_PROGRESS, incident.state());
        assertEquals("u-ananya", incident.callerSn());
        assertEquals("u-sai", incident.assignedToSn());
        assertEquals("Network", incident.teamName(), "the _eicc suffix is ServiceNow's, not ours");
        assertNull(incident.holdReason());
        assertNull(incident.resolutionCode());
    }

    @Test
    void find_convertsTheUtcTimeToTheZoneOfTheApplication() {
        incidentIs(row());

        LocalDateTime expected = LocalDateTime.of(2026, 11, 27, 19, 22, 22).atZone(ZoneId.of("UTC")).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();

        assertEquals(expected, store.find("s1").orElseThrow().createdAt());
    }

    @Test
    void find_readsTheHoldReasonResolutionAndAnUnassignedIncident() {
        incidentIs(row("state", ref("3", "On Hold"), "hold_reason", ref("4", "Awaiting Vendor"), "assigned_to", ref("", ""),
                "close_code", ref("Solution provided", "Solution provided"), "close_notes", ref("done", "done")));

        IncidentRecord incident = store.find("s1").orElseThrow();

        assertEquals(IncidentState.ON_HOLD, incident.state());
        assertEquals(HoldReason.AWAITING_VENDOR, incident.holdReason());
        assertNull(incident.assignedToSn());
        assertEquals("Solution provided", incident.resolutionCode());
    }

    @Test
    void find_whenServiceNowHasNoSuchIncident_isEmpty() {
        when(client.getById(eq("incident"), eq("nope"), anyString())).thenReturn(Optional.empty());

        assertTrue(store.find("nope").isEmpty());
    }

    @Test
    void anAnotherCategoryOfTheInstance_isOther() {
        incidentIs(row("category", ref("a_special_one", "Special")));

        assertEquals("Other", store.find("s1").orElseThrow().category());
    }

    // ------------------------------------------------------------------ lists

    @Test
    void list_mine_asksForTheCallersIncidents_withTheStateAndTheText() {
        when(client.queryPage(eq("incident"), anyString(), anyString(), eq(20), eq(40))).thenReturn(new QueryResult(List.of(row()), 41));

        PageResult page = store.list(new Filter(IncidentScope.MINE, "u-ananya", null, null, IncidentState.NEW, "vpn"), 2, 20);

        assertEquals(1, page.rows().size());
        assertEquals(41L, page.total());
        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("incident"), query.capture(), anyString(), eq(20), eq(40));
        assertEquals("caller_id=u-ananya^state=1^short_descriptionLIKEvpn^ORnumberLIKEvpn^ORDERBYDESCsys_created_on", query.getValue());
    }

    @Test
    void list_assigned_isMineOrUnassignedInMyTeam_twoQueriesJoinedWithNQ() {
        when(client.queryPage(eq("incident"), anyString(), anyString(), anyInt(), anyInt())).thenReturn(new QueryResult(List.of(), 0));

        store.list(new Filter(IncidentScope.ASSIGNED, null, "u-sai", "Network", null, null), 0, 20);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("incident"), query.capture(), anyString(), eq(20), eq(0));
        assertEquals("assigned_to=u-sai^NQassigned_toISEMPTY^assignment_group=g-net^ORDERBYDESCsys_created_on", query.getValue());
    }

    @Test
    void list_all_isTheIncidentsOfTheIccGroups() {
        when(client.queryPage(eq("incident"), anyString(), anyString(), anyInt(), anyInt())).thenReturn(new QueryResult(List.of(), 0));

        store.list(new Filter(IncidentScope.ALL, null, null, null, null, null), 0, 20);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("incident"), query.capture(), anyString(), eq(20), eq(0));
        assertEquals("assignment_group.nameENDSWITH_eicc^ORDERBYDESCsys_created_on", query.getValue());
    }

    @Test
    void aSearchTextCannotBreakTheQuery() {
        when(client.queryPage(eq("incident"), anyString(), anyString(), anyInt(), anyInt())).thenReturn(new QueryResult(List.of(), 0));

        store.list(new Filter(IncidentScope.ALL, null, null, null, null, "a^ORstate=7"), 0, 20);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("incident"), query.capture(), anyString(), anyInt(), anyInt());
        assertTrue(query.getValue().contains("short_descriptionLIKEa ORstate=7"), "the ^ of the text is replaced, so it is text and not a condition");
    }

    // ------------------------------------------------------------------ create, edit, reassign, comments

    @Test
    void create_sendsOurValuesTranslated_andReturnsTheIncidentAsServiceNowHoldsIt() {
        when(client.create(eq("incident"), anyMap())).thenReturn(Map.of("sys_id", "s1", "number", "INC0010007"));
        incidentIs(row("state", ref("1", "New"), "assigned_to", ref("", "")));

        IncidentRecord created = store.create(new NewIncident("VPN keeps dropping", "It drops", "Network", "VPN", 3, 3, "u-ananya", "Network"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(client).create(eq("incident"), fields.capture());
        assertEquals("network", fields.getValue().get("category"));
        assertEquals("vpn", fields.getValue().get("subcategory"));
        assertEquals("3", fields.getValue().get("impact"));
        assertEquals("u-ananya", fields.getValue().get("caller_id"));
        assertEquals("g-net", fields.getValue().get("assignment_group"));
        assertEquals("INC0010007", created.number());
        assertEquals(IncidentState.NEW, created.state());
    }

    @Test
    void create_withAnUnknownCategory_isRefusedBeforeAnythingIsSent() {
        assertThrows(IllegalArgumentException.class,
                () -> store.create(new NewIncident("x", "y", "Cafeteria", null, 3, 3, "u1", "Network")));

        verify(client, never()).create(anyString(), anyMap());
    }

    @Test
    void create_whenTheGroupIsNotInServiceNow_isANotFoundFailure() {
        when(client.findOne("sys_user_group", "name", "Cafeteria_eicc")).thenReturn(Optional.empty());

        ServiceNowException e = assertThrows(ServiceNowException.class,
                () -> store.create(new NewIncident("x", "y", "Network", null, 3, 3, "u1", "Cafeteria")));

        assertEquals(Kind.NOT_FOUND, e.kind());
        assertTrue(e.getMessage().contains("create-eicc-groups.js"));
    }

    @Test
    void edit_sendsOnlyTheChangedFields() {
        incidentIs(row());

        store.edit("s1", new IncidentEdit(null, "A new text", null, null, 1, null));

        assertEquals(List.of(Map.of("description", "A new text", "impact", "1")), updatesSent());
    }

    @Test
    void edit_withNothingChanged_sendsNothing() {
        incidentIs(row());

        store.edit("s1", new IncidentEdit(null, null, null, null, null, null));

        verify(client, never()).update(anyString(), anyString(), anyMap());
    }

    @Test
    void reassign_sendsTheGroupOfTheNewTeam() {
        incidentIs(row("state", ref("1", "New")));

        store.reassign("s1", "Database");

        assertEquals(List.of(Map.of("assignment_group", "g-db")), updatesSent());
    }

    @Test
    void addComment_putsTheAuthorInFrontOfTheText_andUsesTheRightField() {
        store.addComment("s1", "Sai Vivek", false, "Please send a screenshot");
        store.addComment("s1", "Sai Vivek", true, "Checking the uplink");

        verify(client).update("incident", "s1", Map.of("comments", "[Sai Vivek] Please send a screenshot"));
        verify(client).update("incident", "s1", Map.of("work_notes", "[Sai Vivek] Checking the uplink"));
    }

    @Test
    void comments_areReadFromBothFields_oldestFirst_withTheirAuthors() {
        when(client.getById(eq("incident"), eq("s1"), anyString())).thenReturn(Optional.of(Map.of(
                "comments", ref("", "2026-11-27 11:25:03 - ICC Integration (Comments)\n[Ananya Iyer] It came back\n\n"),
                "work_notes", ref("", "2026-11-27 11:23:27 - ICC Integration (Work notes)\n[Sai Vivek] Checking the cable\n\n"))));

        List<CommentRecord> comments = store.comments("s1");

        assertEquals(2, comments.size());
        assertEquals("Sai Vivek", comments.get(0).author());
        assertTrue(comments.get(0).workNote());
        assertEquals("Ananya Iyer", comments.get(1).author());
        assertEquals("It came back", comments.get(1).body());
    }

    // ------------------------------------------------------------------ moves

    @Test
    void resolve_isOneUpdate_withTheCloseCodeNotesAndComment() {
        incidentIs(row(), row("state", ref("6", "Resolved"), "close_code", ref("Solution provided", "Solution provided")));

        IncidentRecord after = store.transition("s1", Transition.to(IncidentState.RESOLVED)
                .withResolution("Solution provided", "Replaced the profile")
                .withComment("Sai Vivek", "Fixed it", false));

        assertEquals(IncidentState.RESOLVED, after.state());
        List<Map<String, Object>> updates = updatesSent();
        assertEquals(1, updates.size());
        assertEquals("6", updates.get(0).get("state"));
        assertEquals("Solution provided", updates.get(0).get("close_code"));
        assertEquals("Replaced the profile", updates.get(0).get("close_notes"));
        assertEquals("[Sai Vivek] Fixed it", updates.get(0).get("comments"));
    }

    @Test
    void aNewIncidentThatIsResolved_isWalkedThroughInProgress() {
        incidentIs(row("state", ref("1", "New")), row("state", ref("6", "Resolved")));

        store.transition("s1", Transition.to(IncidentState.RESOLVED).withResolution("Solution provided", "done"));

        List<Map<String, Object>> updates = updatesSent();
        assertEquals(List.of("2", "6"), updates.stream().map(u -> u.get("state")).toList());
        assertEquals("done", updates.get(1).get("close_notes"));
    }

    @Test
    void accept_movesToInProgress_andSetsTheAssignee() {
        incidentIs(row("state", ref("1", "New"), "assigned_to", ref("", "")), row());

        store.transition("s1", Transition.to(IncidentState.IN_PROGRESS).withAssignee("u-sai"));

        assertEquals(List.of(Map.of("state", "2", "assigned_to", "u-sai")), updatesSent());
    }

    @Test
    void hold_sendsTheReason_andResumeTakesItAway() {
        incidentIs(row(), row("state", ref("3", "On Hold"), "hold_reason", ref("4", "Awaiting Vendor")));
        store.transition("s1", Transition.to(IncidentState.ON_HOLD).withHold(HoldReason.AWAITING_VENDOR).withComment("Sai Vivek", "Waiting for the vendor", true));
        List<Map<String, Object>> hold = updatesSent();
        assertEquals("3", hold.get(0).get("state"));
        assertEquals("4", hold.get(0).get("hold_reason"));
        assertEquals("[Sai Vivek] Waiting for the vendor", hold.get(0).get("work_notes"));
    }

    @Test
    void resume_clearsTheHoldReason() {
        incidentIs(row("state", ref("3", "On Hold"), "hold_reason", ref("4", "Awaiting Vendor")), row());

        store.transition("s1", Transition.to(IncidentState.IN_PROGRESS));

        assertEquals(List.of(Map.of("state", "2", "hold_reason", "")), updatesSent());
    }

    @Test
    void reopen_toNew_carriesTheReasonAndClearsTheAssigneeInTheSameUpdate() {
        incidentIs(row("state", ref("6", "Resolved")), row("state", ref("1", "New")));

        store.transition("s1", Transition.to(IncidentState.NEW).withAssignee("").withComment("Ananya Iyer", "Reopened: it came back", false));

        List<Map<String, Object>> updates = updatesSent();
        assertEquals(1, updates.size());
        assertEquals("1", updates.get(0).get("state"));
        assertEquals("", updates.get(0).get("assigned_to"));
        assertEquals("[Ananya Iyer] Reopened: it came back", updates.get(0).get("comments"));
    }

    @Test
    void cancelAndClose_areSingleSteps() {
        incidentIs(row(), row("state", ref("8", "Canceled")));
        store.transition("s1", Transition.to(IncidentState.CANCELLED));
        assertEquals(List.of("8"), updatesSent().stream().map(u -> u.get("state")).toList());
    }

    @Test
    void whenServiceNowDoesNotTakeTheState_theMoveIsReportedAsRefused() {
        // the business rules (or something else) left the incident where it was
        incidentIs(row("state", ref("6", "Resolved")), row("state", ref("6", "Resolved")));

        ServiceNowException e = assertThrows(ServiceNowException.class,
                () -> store.transition("s1", Transition.to(IncidentState.CANCELLED)));

        assertEquals(Kind.RULE_REFUSED, e.kind());
    }

    @Test
    void aRuleRefusalOfServiceNow_isPassedOnAsIs() {
        incidentIs(row("state", ref("6", "Resolved")));
        when(client.update(eq("incident"), eq("s1"), anyMap()))
                .thenThrow(new ServiceNowException(Kind.RULE_REFUSED, 403, "Only a New, In Progress or On Hold incident can be cancelled.", null));

        ServiceNowException e = assertThrows(ServiceNowException.class,
                () -> store.transition("s1", Transition.to(IncidentState.CANCELLED)));

        assertEquals("Only a New, In Progress or On Hold incident can be cancelled.", e.getMessage());
    }

    @Test
    void resolveWithACloseCodeThatIsNotInTheList_isRefusedBeforeAnythingIsSent() {
        incidentIs(row());

        assertThrows(IllegalArgumentException.class,
                () -> store.transition("s1", Transition.to(IncidentState.RESOLVED).withResolution("Fixed", "x")));

        verify(client, never()).update(anyString(), anyString(), anyMap());
    }

    @Test
    void holdWithoutAReason_isRefusedBeforeAnythingIsSent() {
        incidentIs(row());

        assertThrows(IllegalArgumentException.class, () -> store.transition("s1", Transition.to(IncidentState.ON_HOLD)));

        verify(client, never()).update(anyString(), anyString(), anyMap());
    }

    @Test
    void theStepsToEachTarget_followServiceNowsOneStepAtATime() {
        assertEquals(List.of(), ServiceNowIncidentStore.hops("2", "2"));
        assertEquals(List.of("2"), ServiceNowIncidentStore.hops("1", "2"));
        assertEquals(List.of("2", "3"), ServiceNowIncidentStore.hops("1", "3"));
        assertEquals(List.of("2", "6"), ServiceNowIncidentStore.hops("1", "6"));
        assertEquals(List.of("7"), ServiceNowIncidentStore.hops("6", "7"));
        assertEquals(List.of("8"), ServiceNowIncidentStore.hops("2", "8"));
        assertEquals(List.of("1"), ServiceNowIncidentStore.hops("6", "1"));
    }

    // ------------------------------------------------------------------ counts

    @Test
    void countByState_usesOurNames_andOnlyIccIncidents() {
        when(client.countBy("incident", "assignment_group.nameENDSWITH_eicc", "state")).thenReturn(Map.of("1", 4L, "2", 5L, "7", 3L, "99", 1L));

        Map<IncidentState, Long> counts = store.countByState();

        assertEquals(4L, counts.get(IncidentState.NEW));
        assertEquals(5L, counts.get(IncidentState.IN_PROGRESS));
        assertEquals(3L, counts.get(IncidentState.CLOSED));
        assertEquals(3, counts.size(), "a state of the instance that we do not use is left out");
    }

    @Test
    void countByPriority_asksServiceNowToCount() {
        when(client.countBy("incident", "assignment_group.nameENDSWITH_eicc", "priority")).thenReturn(Map.of("1", 2L, "4", 6L));

        assertEquals(6L, store.countByPriority().get(4));
        assertEquals(2L, store.countByPriority().get(1));
    }

    @Test
    void countCriticalOpen_asksForPriorityOneInTheOpenStates() {
        when(client.count(eq("incident"), anyString())).thenReturn(3L);

        assertEquals(3L, store.countCriticalOpen());
        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).count(eq("incident"), query.capture());
        assertEquals("assignment_group.nameENDSWITH_eicc^priority=1^stateIN1,2,3", query.getValue());
    }

    @Test
    void createdTimes_readsOnlyTheTimeField() {
        when(client.queryPage(eq("incident"), anyString(), eq("sys_created_on"), eq(1000), eq(0)))
                .thenReturn(new QueryResult(List.of(Map.of("sys_created_on", ref("2026-11-27 19:22:22", "x")), Map.of("sys_created_on", ref("", ""))), 2));

        assertEquals(1, store.createdTimes(7).size(), "a row without a time is left out");
    }

    @Test
    void changedRecently_asksForTheIccIncidentsUpdatedInTheLastMinutes_withServiceNowsOwnClock() {
        when(client.queryPage(eq("incident"), anyString(), anyString(), eq(200), eq(0))).thenReturn(new QueryResult(List.of(
                Map.of("sys_id", ref("s1", "s1"), "number", ref("INC0010008", "INC0010008"), "state", ref("2", "In Progress"),
                        "caller_id", ref("u-ananya", "Ananya Iyer"), "sys_updated_on", ref("2026-11-28 09:30:00", "x")),
                Map.of("sys_id", ref("s2", "s2"), "number", ref("INC0010009", "INC0010009"), "state", ref("99", "?"),
                        "caller_id", ref("", ""), "sys_updated_on", ref("2026-11-28 09:31:00", "x"))), 2));

        List<IncidentStore.ChangedIncident> changed = store.changedRecently(3);

        assertEquals(1, changed.size(), "a state of the instance that we do not use is left out");
        assertEquals("INC0010008", changed.get(0).number());
        assertEquals(IncidentState.IN_PROGRESS, changed.get(0).state());
        assertEquals("u-ananya", changed.get(0).callerSn());
        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("incident"), query.capture(), anyString(), eq(200), eq(0));
        assertEquals("assignment_group.nameENDSWITH_eicc^sys_updated_on>=javascript:gs.minutesAgoStart(3)^ORDERBYsys_updated_on", query.getValue());
    }

    @Test
    void withNoSuffix_theScopeIsEveryIncidentWithAGroup() {
        ServiceNowIncidentStore plain = new ServiceNowIncidentStore(client, "", "America/Los_Angeles");

        assertEquals("assignment_groupISNOTEMPTY", plain.iccScope());
        verify(client, times(0)).count(anyString(), any());
    }
}
