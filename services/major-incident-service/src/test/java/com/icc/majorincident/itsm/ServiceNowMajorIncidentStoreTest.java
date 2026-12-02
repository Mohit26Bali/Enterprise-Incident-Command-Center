package com.icc.majorincident.itsm;

import com.icc.majorincident.entity.MajorIncidentStatus;
import com.icc.majorincident.entity.TimelineEntryType;
import com.icc.majorincident.itsm.MajorIncidentStore.Declaration;
import com.icc.majorincident.itsm.MajorIncidentStore.Filter;
import com.icc.majorincident.itsm.MajorIncidentStore.PageResult;
import com.icc.majorincident.itsm.MajorIncidentStore.TimelineRecord;
import com.icc.servicenow.QueryResult;
import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The major incident in ServiceNow, with the client replaced by a mock: no live instance, no password (D48). */
class ServiceNowMajorIncidentStoreTest {

    private static final String API = "/api/2261903/icc_major_incident";

    private ServiceNowClient client;
    private ServiceNowMajorIncidentStore store;

    @BeforeEach
    void setUp() {
        client = mock(ServiceNowClient.class);
        store = new ServiceNowMajorIncidentStore(client, API, "_eicc", "America/Los_Angeles");
    }

    private static Map<String, Object> ref(String value, String display) {
        return Map.of("value", value, "display_value", display);
    }

    /** One incident row, the way ServiceNow answers with display values; the given pairs replace the defaults. */
    private static Map<String, Object> row(Object... overrides) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sys_id", ref("s1", "s1"));
        row.put("number", ref("INC0010065", "INC0010065"));
        row.put("short_description", ref("Core router down", "Core router down"));
        row.put("priority", ref("1", "1 - Critical"));
        row.put("state", ref("1", "New"));
        row.put("major_incident_state", ref("accepted", "Accepted"));
        row.put("assigned_to", ref("", ""));
        row.put("proposed_by", ref("u-sai", "Sai Vivek"));
        row.put("proposed_on", ref("2026-11-29 13:49:20", "x"));
        row.put("business_impact", ref("Building B has no network", "Building B has no network"));
        row.put("opened_at", ref("2026-11-29 13:40:00", "x"));
        row.put("resolved_at", ref("", ""));
        row.put("closed_at", ref("", ""));
        row.put("sys_updated_on", ref("2026-11-29 13:50:00", "x"));
        row.put("work_notes", ref("", ""));
        for (int i = 0; i < overrides.length; i += 2) {
            row.put((String) overrides[i], overrides[i + 1]);
        }
        return row;
    }

    private static String notes(String... entries) {
        // ServiceNow gives the work notes as one text, newest first
        return String.join("\n\n", entries);
    }

    // ------------------------------------------------------------------ reading

    @Test
    void find_ofAnAcceptedMajorIncident_mapsTheFields() {
        when(client.getById(eq("incident"), eq("s1"), anyString())).thenReturn(Optional.of(row("assigned_to", ref("u-ananya", "Ananya Iyer"))));

        MajorIncidentRecord record = store.find("s1").orElseThrow();

        assertEquals("INC0010065", record.number());
        assertEquals("Building B has no network", record.impactSummary());
        assertEquals(MajorIncidentStatus.DECLARED, record.status());
        assertEquals(1, record.priority());
        assertEquals("u-ananya", record.commanderSn());
        assertEquals("u-sai", record.declaredBySn());
    }

    @Test
    void find_ofAnIncidentThatIsNotAMajorIncident_isEmpty() {
        when(client.getById(eq("incident"), eq("s1"), anyString())).thenReturn(Optional.of(row("major_incident_state", ref("", ""))));
        assertTrue(store.find("s1").isEmpty());

        when(client.getById(eq("incident"), eq("s2"), anyString())).thenReturn(Optional.of(row("major_incident_state", ref("rejected", "Rejected"))));
        assertTrue(store.find("s2").isEmpty());
    }

    @Test
    void theStatus_isTheStateOfTheIncident() {
        assertEquals(MajorIncidentStatus.DECLARED, ServiceNowMajorIncidentStore.statusOf("1"));
        assertEquals(MajorIncidentStatus.MITIGATING, ServiceNowMajorIncidentStore.statusOf("2"));
        assertEquals(MajorIncidentStatus.MITIGATING, ServiceNowMajorIncidentStore.statusOf("3"));
        assertEquals(MajorIncidentStatus.RESOLVED, ServiceNowMajorIncidentStore.statusOf("6"));
        assertEquals(MajorIncidentStatus.CLOSED, ServiceNowMajorIncidentStore.statusOf("7"));
        assertEquals(MajorIncidentStatus.CLOSED, ServiceNowMajorIncidentStore.statusOf("8"));
        assertNull(ServiceNowMajorIncidentStore.statusOf("99"));
    }

    @Test
    void theSummary_isTheOldestMarkedWorkNote_andTheTitleOfTheIncidentWhenThereIsNone() {
        String journal = notes(
                "2026-11-29 05:55:00 - ICC Integration (Work notes)\n[Sai Vivek] MI-UPDATE: Switch replaced",
                "2026-11-29 05:49:21 - ICC Integration (Work notes)\n[Sai Vivek] MI-SUMMARY: Building B is offline");
        when(client.getById(eq("incident"), eq("s1"), anyString())).thenReturn(Optional.of(row("work_notes", ref("", journal))));

        assertEquals("Building B is offline", store.find("s1").orElseThrow().summary());

        when(client.getById(eq("incident"), eq("s2"), anyString())).thenReturn(Optional.of(row()));
        assertEquals("Core router down", store.find("s2").orElseThrow().summary());
    }

    @Test
    void list_asksForTheMajorIncidentsOfIccGroups_newestFirst_andForOneStatusWhenAsked() {
        when(client.queryPage(eq("incident"), anyString(), anyString(), anyInt(), anyInt())).thenReturn(new QueryResult(List.of(row()), 12));

        PageResult page = store.list(new Filter(MajorIncidentStatus.MITIGATING), 1, 5);

        assertEquals(12, page.total());
        assertEquals(1, page.rows().size());
        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        verify(client).queryPage(eq("incident"), query.capture(), anyString(), eq(5), eq(5));
        assertEquals("assignment_group.nameENDSWITH_eicc^major_incident_state=accepted^stateIN2,3^ORDERBYDESCsys_created_on", query.getValue());
    }

    @Test
    void list_withoutAStatus_hasNoStateClause() {
        assertEquals("assignment_group.nameENDSWITH_eicc^major_incident_state=accepted^ORDERBYDESCsys_created_on", store.queryFor(new Filter(null)));
    }

    @Test
    void theTimeline_isTheMarkedWorkNotes_oldestFirst_andOtherNotesAreLeftOut() {
        String journal = notes(
                "2026-11-29 06:10:00 - ICC Integration (Work notes)\n[Sai Vivek] MI-STATUS: Status changed from DECLARED to MITIGATING",
                "2026-11-29 06:00:00 - Abel Tuter (Work notes)\nChecked the cable",
                "2026-11-29 05:55:00 - ICC Integration (Work notes)\n[Ananya Iyer] MI-UPDATE: Switch replaced",
                "2026-11-29 05:49:21 - ICC Integration (Work notes)\n[Sai Vivek] MI-SUMMARY: Building B is offline");
        when(client.getById(eq("incident"), eq("s1"), eq("work_notes"))).thenReturn(Optional.of(Map.of("work_notes", ref("", journal))));

        List<TimelineRecord> timeline = store.timeline("s1");

        assertEquals(2, timeline.size());
        assertEquals(TimelineEntryType.UPDATE, timeline.get(0).type());
        assertEquals("Ananya Iyer", timeline.get(0).author());
        assertEquals("Switch replaced", timeline.get(0).text());
        assertEquals(TimelineEntryType.STATUS_CHANGE, timeline.get(1).type());
        assertEquals("Status changed from DECLARED to MITIGATING", timeline.get(1).text());
    }

    @Test
    void theCounts_areMergedIntoTheFourStatuses() {
        when(client.countBy(eq("incident"), eq("assignment_group.nameENDSWITH_eicc^major_incident_state=accepted"), eq("state"))).thenReturn(Map.of("1", 2L, "2", 3L, "3", 1L, "6", 4L, "7", 5L, "8", 1L, "99", 7L));

        Map<MajorIncidentStatus, Long> counts = store.countByStatus();

        assertEquals(2L, counts.get(MajorIncidentStatus.DECLARED));
        assertEquals(4L, counts.get(MajorIncidentStatus.MITIGATING));
        assertEquals(4L, counts.get(MajorIncidentStatus.RESOLVED));
        assertEquals(6L, counts.get(MajorIncidentStatus.CLOSED));
    }

    // ------------------------------------------------------------------ writing

    @Test
    void declare_goesThroughTheScriptedApi_thenKeepsTheSummaryAsAWorkNote_andReturnsTheMajorIncident() {
        when(client.getById(eq("incident"), eq("s1"), anyString())).thenReturn(Optional.of(row()));

        MajorIncidentRecord record = store.declare("s1", new Declaration("Building B is offline", "Building B has no network", "u-sai"), "Sai Vivek");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(client).callApi(eq(HttpMethod.POST), eq(API + "/s1/declare"), body.capture());
        assertEquals("Building B has no network", body.getValue().get("business_impact"));
        assertEquals("u-sai", body.getValue().get("proposed_by"));
        verify(client).update("incident", "s1", Map.of("work_notes", "[Sai Vivek] MI-SUMMARY: Building B is offline"));
        assertEquals("INC0010065", record.number());
    }

    @Test
    void declare_whenServiceNowRefuses_noSummaryIsWritten() {
        when(client.callApi(eq(HttpMethod.POST), anyString(), anyMap()))
                .thenThrow(new ServiceNowException(ServiceNowException.Kind.RULE_REFUSED, 409, "Incident INC0010065 is already a major incident", null));

        assertThrows(ServiceNowException.class, () -> store.declare("s1", new Declaration("s", "i", null), "Sai Vivek"));
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).update(anyString(), anyString(), anyMap());
    }

    @Test
    void declare_withoutThePathOfTheApi_saysWhatToSet() {
        ServiceNowMajorIncidentStore noPath = new ServiceNowMajorIncidentStore(client, "", "_eicc", "America/Los_Angeles");

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> noPath.declare("s1", new Declaration("s", "i", null), "x"));
        assertTrue(e.getMessage().contains("SERVICENOW_MAJOR_INCIDENT_API"));
    }

    @Test
    void addTimeline_writesAMarkedWorkNote_withTheAuthorInBrackets() {
        store.addTimeline("s1", "Ananya Iyer", TimelineEntryType.UPDATE, "Switch replaced");
        store.addTimeline("s1", "Sai Vivek", TimelineEntryType.STATUS_CHANGE, "Status changed from DECLARED to MITIGATING");

        verify(client).update("incident", "s1", Map.of("work_notes", "[Ananya Iyer] MI-UPDATE: Switch replaced"));
        verify(client).update("incident", "s1", Map.of("work_notes", "[Sai Vivek] MI-STATUS: Status changed from DECLARED to MITIGATING"));
    }

    @Test
    void theTimesAreShownInTheZoneOfTheApplication() {
        MajorIncidentRecord record = store.toRecord(row());
        java.time.LocalDateTime expected = java.time.LocalDateTime.of(2026, 11, 29, 13, 49, 20)
                .atZone(ZoneId.of("UTC")).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        assertEquals(expected, record.declaredAt());
    }
}
