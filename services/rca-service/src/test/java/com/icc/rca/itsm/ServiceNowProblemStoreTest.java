package com.icc.rca.itsm;

import com.icc.rca.entity.ProblemAction;
import com.icc.rca.entity.ProblemStatus;
import com.icc.rca.entity.ResolutionCode;
import com.icc.rca.itsm.ProblemStore.ActionData;
import com.icc.rca.itsm.ProblemStore.Filter;
import com.icc.rca.itsm.ProblemStore.NewProblem;
import com.icc.rca.itsm.ProblemStore.PageResult;
import com.icc.rca.itsm.ProblemStore.ProblemEdit;
import com.icc.servicenow.QueryResult;
import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The problem in ServiceNow, with the client replaced by a mock: no live instance, no password (D44). */
class ServiceNowProblemStoreTest {

    private static final String API = "/api/2261903/icc_problem";

    private ServiceNowClient client;
    private ServiceNowProblemStore store;

    @BeforeEach
    void setUp() {
        client = mock(ServiceNowClient.class);
        store = new ServiceNowProblemStore(client, API);
    }

    private static Map<String, Object> ref(String value, String display) {
        return Map.of("value", value, "display_value", display);
    }

    /** One problem row, the way ServiceNow answers with display values; the given pairs replace the defaults. */
    private static Map<String, Object> row(Object... overrides) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sys_id", ref("p1", "p1"));
        row.put("number", ref("PRB0040020", "PRB0040020"));
        row.put("short_description", ref("Primary database ran out of memory", "x"));
        row.put("description", ref("The orders application was down", "x"));
        row.put("state", ref("103", "Root Cause Analysis"));
        row.put("impact", ref("1", "1 - High"));
        row.put("urgency", ref("2", "2 - Medium"));
        row.put("priority", ref("2", "2 - High"));
        row.put("assigned_to", ref("u-sai", "Sai Vivek"));
        row.put("cause_notes", ref("Memory leak", "Memory leak"));
        row.put("fix_notes", ref("", ""));
        row.put("workaround", ref("Restart by hand", "Restart by hand"));
        row.put("workaround_applied", ref("false", "false"));
        row.put("resolution_code", ref("", ""));
        row.put("close_notes", ref("", ""));
        row.put("duplicate_of", ref("", ""));
        row.put("reopen_count", ref("1", "1"));
        row.put("opened_at", ref("2026-11-28 10:00:00", "x"));
        row.put("sys_created_on", ref("2026-11-28 10:00:00", "x"));
        row.put("sys_updated_on", ref("2026-11-28 10:30:00", "x"));
        row.put("resolved_at", ref("", ""));
        row.put("closed_at", ref("", ""));
        row.put("opened_by", ref("u-vinod", "Vinod Kumar"));
        for (int i = 0; i < overrides.length; i += 2) {
            row.put((String) overrides[i], overrides[i + 1]);
        }
        return row;
    }

    private void problemIs(Map<String, Object>... rows) {
        var stub = when(client.getById(eq("problem"), eq("p1"), anyString()));
        var chained = stub.thenReturn(Optional.of(rows[0]));
        for (int i = 1; i < rows.length; i++) {
            chained = chained.thenReturn(Optional.of(rows[i]));
        }
    }

    // ------------------------------------------------------------------ reading

    @Test
    void find_turnsTheRowIntoOurProblem() {
        problemIs(row());

        ProblemRecord problem = store.find("p1").orElseThrow();

        assertEquals("PRB0040020", problem.number());
        assertEquals(ProblemStatus.ROOT_CAUSE_ANALYSIS, problem.status());
        assertEquals(1, problem.impact());
        assertEquals(2, problem.urgency());
        assertEquals(2, problem.priority());
        assertEquals("u-sai", problem.assignedToSn());
        assertEquals("Memory leak", problem.causeNotes());
        assertNull(problem.fixNotes(), "an empty field is null");
        assertEquals("Restart by hand", problem.workaround());
        assertFalse(problem.workaroundApplied());
        assertNull(problem.resolutionCode());
        assertEquals(1, problem.reopenCount());
    }

    @Test
    void find_convertsTheUtcTimeToTheZoneOfTheApplication() {
        problemIs(row());

        LocalDateTime expected = LocalDateTime.of(2026, 11, 28, 10, 0, 0).atZone(ZoneId.of("UTC")).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();

        assertEquals(expected, store.find("p1").orElseThrow().createdAt());
    }

    @Test
    void find_readsAClosedProblemWithItsEnding() {
        problemIs(row("state", ref("107", "Closed"), "resolution_code", ref("canceled", "Canceled"), "close_notes", ref("Not needed", "Not needed"),
                "closed_at", ref("2026-11-28 11:00:00", "x"), "workaround_applied", ref("true", "true"), "duplicate_of", ref("p9", "PRB9")));

        ProblemRecord problem = store.find("p1").orElseThrow();

        assertEquals(ProblemStatus.CLOSED, problem.status());
        assertEquals(ResolutionCode.CANCELED, problem.resolutionCode());
        assertEquals("Not needed", problem.closeNotes());
        assertTrue(problem.workaroundApplied());
        assertEquals("p9", problem.duplicateOfSn());
        assertTrue(problem.closedAt() != null);
    }

    @Test
    void find_whenServiceNowHasNoSuchProblem_isEmpty() {
        when(client.getById(eq("problem"), eq("nope"), anyString())).thenReturn(Optional.empty());

        assertTrue(store.find("nope").isEmpty());
    }

    @Test
    void aStateWeDoNotUse_isNew() {
        problemIs(row("state", ref("105", "Something else")));

        assertEquals(ProblemStatus.NEW, store.find("p1").orElseThrow().status());
    }

    // ------------------------------------------------------------------ lists and counts

    @Test
    void list_asksForTheProblemsOfIcc_withTheStateAndTheText_newestFirst() {
        when(client.queryPage(eq("problem"), anyString(), anyString(), eq(20), eq(20))).thenReturn(new QueryResult(List.of(row()), 21));

        PageResult page = store.list(new Filter(ProblemStatus.ASSESS, "memory"), 1, 20);

        assertEquals(1, page.rows().size());
        assertEquals(21L, page.total());
        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("problem"), query.capture(), anyString(), eq(20), eq(20));
        assertEquals("correlation_idSTARTSWITHicc-problem-^state=102^short_descriptionLIKEmemory^ORnumberLIKEmemory^ORDERBYDESCsys_created_on", query.getValue());
    }

    @Test
    void list_withoutAFilter_isEveryProblemOfIcc() {
        when(client.queryPage(eq("problem"), anyString(), anyString(), anyInt(), anyInt())).thenReturn(new QueryResult(List.of(), 0));

        store.list(new Filter(null, null), 0, 20);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("problem"), query.capture(), anyString(), eq(20), eq(0));
        assertEquals("correlation_idSTARTSWITHicc-problem-^ORDERBYDESCsys_created_on", query.getValue());
    }

    @Test
    void aSearchTextCannotBreakTheQuery() {
        when(client.queryPage(eq("problem"), anyString(), anyString(), anyInt(), anyInt())).thenReturn(new QueryResult(List.of(), 0));

        store.list(new Filter(null, "a^ORstate=107"), 0, 20);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("problem"), query.capture(), anyString(), anyInt(), anyInt());
        assertTrue(query.getValue().contains("short_descriptionLIKEa ORstate=107"), "the ^ of the text is replaced, so it is text and not a condition");
    }

    @Test
    void countByStatus_usesOurNames_andLeavesOutStatesWeDoNotUse() {
        when(client.countBy("problem", "correlation_idSTARTSWITHicc-problem-", "state")).thenReturn(Map.of("101", 1L, "103", 2L, "107", 4L, "105", 9L));

        Map<ProblemStatus, Long> counts = store.countByStatus();

        assertEquals(1L, counts.get(ProblemStatus.NEW));
        assertEquals(2L, counts.get(ProblemStatus.ROOT_CAUSE_ANALYSIS));
        assertEquals(4L, counts.get(ProblemStatus.CLOSED));
        assertEquals(3, counts.size());
    }

    // ------------------------------------------------------------------ create and edit

    @Test
    void create_sendsOurValues_withACorrelationIdOfIcc_andReturnsTheProblemAsServiceNowHoldsIt() {
        when(client.create(eq("problem"), anyMap())).thenReturn(Map.of("sys_id", "p1", "number", "PRB0040020"));
        problemIs(row("state", ref("102", "Assess")));

        ProblemRecord created = store.create(new NewProblem("Primary database ran out of memory", "It was down", 1, 2, "u-sai", "u-vinod"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(client).create(eq("problem"), fields.capture());
        assertEquals("Primary database ran out of memory", fields.getValue().get("short_description"));
        assertEquals("1", fields.getValue().get("impact"));
        assertEquals("2", fields.getValue().get("urgency"));
        assertEquals("u-sai", fields.getValue().get("assigned_to"));
        assertEquals("u-vinod", fields.getValue().get("opened_by"));
        assertEquals("u-vinod", created.openedBySn());
        assertTrue(String.valueOf(fields.getValue().get("correlation_id")).startsWith("icc-problem-"));
        assertEquals("PRB0040020", created.number());
        assertEquals(ProblemStatus.ASSESS, created.status());
    }

    @Test
    void create_withoutAnAssignee_sendsNoAssignee() {
        when(client.create(eq("problem"), anyMap())).thenReturn(Map.of("sys_id", "p1", "number", "PRB0040020"));
        problemIs(row("state", ref("101", "New"), "assigned_to", ref("", "")));

        store.create(new NewProblem("t", "d", 3, 3, null, null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(client).create(eq("problem"), fields.capture());
        assertFalse(fields.getValue().containsKey("assigned_to"));
    }

    @Test
    void edit_sendsOnlyTheChangedFields_andNeverTheState() {
        problemIs(row());

        store.edit("p1", new ProblemEdit(1, null, null, "New cause", null, null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(client).update(eq("problem"), eq("p1"), fields.capture());
        assertEquals(Map.of("impact", "1", "cause_notes", "New cause"), fields.getValue());
    }

    @Test
    void edit_withNothingChanged_sendsNothing() {
        problemIs(row());

        store.edit("p1", new ProblemEdit(null, null, null, null, null, null));

        verify(client, never()).update(anyString(), anyString(), anyMap());
    }

    // ------------------------------------------------------------------ the buttons

    @Test
    void availableActions_areAskedOfServiceNow_andUnknownOnesAreLeftOut() {
        when(client.callApi(HttpMethod.GET, API + "/p1/actions", null)).thenReturn(Map.of("state", "103", "actions", List.of("FIX", "ACCEPT_RISK", "SOMETHING_NEW")));

        assertEquals(List.of(ProblemAction.FIX, ProblemAction.ACCEPT_RISK), store.availableActions("p1"));
    }

    @Test
    void press_callsTheApiOfServiceNow_withOnlyTheFieldsOfTheButton_andReturnsTheProblemAfterwards() {
        when(client.callApi(eq(HttpMethod.POST), eq(API + "/p1/FIX"), anyMap())).thenReturn(Map.of("state", "104"));
        problemIs(row("state", ref("104", "Fix in Progress")));

        ProblemRecord after = store.press("p1", ProblemAction.FIX, new ActionData(null, "Memory leak", "Restart nightly", "By hand", null, null, null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(client).callApi(eq(HttpMethod.POST), eq(API + "/p1/FIX"), body.capture());
        assertEquals(Map.of("cause_notes", "Memory leak", "fix_notes", "Restart nightly", "workaround", "By hand"), body.getValue());
        assertEquals(ProblemStatus.FIX_IN_PROGRESS, after.status());
    }

    @Test
    void press_cancel_sendsTheReason_asTheCloseNotes() {
        when(client.callApi(eq(HttpMethod.POST), eq(API + "/p1/CANCEL"), anyMap())).thenReturn(Map.of("state", "107"));
        problemIs(row("state", ref("107", "Closed")));

        store.press("p1", ProblemAction.CANCEL, new ActionData(null, null, null, null, null, null, "Not needed any more"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(client).callApi(eq(HttpMethod.POST), eq(API + "/p1/CANCEL"), body.capture());
        assertEquals(Map.of("close_notes", "Not needed any more"), body.getValue());
    }

    @Test
    void press_acceptRiskAndMarkDuplicate_sendTheirFields() {
        when(client.callApi(eq(HttpMethod.POST), anyString(), anyMap())).thenReturn(Map.of("state", "107"));
        problemIs(row("state", ref("107", "Closed")), row("state", ref("107", "Closed")));

        store.press("p1", ProblemAction.ACCEPT_RISK, new ActionData(null, null, null, "Standby node", true, null, "Accepted by the board"));
        store.press("p1", ProblemAction.MARK_DUPLICATE, new ActionData(null, null, null, null, null, "p9", null));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(client).callApi(eq(HttpMethod.POST), eq(API + "/p1/ACCEPT_RISK"), body.capture());
        assertEquals(Map.of("workaround", "Standby node", "workaround_applied", true, "close_notes", "Accepted by the board"), body.getValue());
        verify(client).callApi(eq(HttpMethod.POST), eq(API + "/p1/MARK_DUPLICATE"), eq(Map.of("duplicate_of", "p9")));
    }

    @Test
    void press_aRefusalOfServiceNow_isPassedOnAsIs() {
        when(client.callApi(eq(HttpMethod.POST), anyString(), anyMap()))
                .thenThrow(new ServiceNowException(Kind.RULE_REFUSED, 409, "Assigned to is required to assess a problem", null));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> store.press("p1", ProblemAction.ASSESS, ActionData.none()));

        assertEquals(Kind.RULE_REFUSED, e.kind());
        assertEquals("Assigned to is required to assess a problem", e.getMessage());
        verify(client, never()).getById(anyString(), anyString(), any());
    }

    @Test
    void withoutThePathOfTheApi_aButtonAndTheActionsSayWhatIsMissing() {
        ServiceNowProblemStore noPath = new ServiceNowProblemStore(client, "");

        ServiceNowException pressed = assertThrows(ServiceNowException.class, () -> noPath.press("p1", ProblemAction.CONFIRM, ActionData.none()));
        ServiceNowException asked = assertThrows(ServiceNowException.class, () -> noPath.availableActions("p1"));

        assertTrue(pressed.getMessage().contains("SERVICENOW_PROBLEM_API"));
        assertTrue(asked.getMessage().contains("SERVICENOW_PROBLEM_API"));
    }

    @Test
    void aTrailingSlashOnThePathOfTheApi_isIgnored() {
        ServiceNowProblemStore slash = new ServiceNowProblemStore(client, API + "/");
        when(client.callApi(HttpMethod.GET, API + "/p1/actions", null)).thenReturn(Map.of("actions", List.of("ASSESS")));

        assertEquals(List.of(ProblemAction.ASSESS), slash.availableActions("p1"));
    }
}
