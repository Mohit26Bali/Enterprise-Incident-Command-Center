package com.icc.majorincident.itsm;

import com.icc.majorincident.entity.MajorIncidentStatus;
import com.icc.majorincident.entity.TimelineEntryType;
import com.icc.servicenow.JournalParser;
import com.icc.servicenow.QueryResult;
import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import com.icc.servicenow.mapping.StateMapping;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The major incident data in ServiceNow (D48).
 * <ul>
 *   <li>A major incident is an incident whose major_incident_state is "accepted", of a group of ICC (the group suffix).</li>
 *   <li>Declaring goes through the Scripted REST API "ICC Major Incident Actions" (servicenow/create-major-incident-api.js): the Table API
 *       ignores that field.</li>
 *   <li>The status is the incident's own state; the commander is its assignee; the timeline and the summary are work notes that start with a
 *       marker (MI-UPDATE, MI-STATUS, MI-SUMMARY), written as "[Author] marker: text" like every ICC comment.</li>
 * </ul>
 */
@Component
public class ServiceNowMajorIncidentStore implements MajorIncidentStore {

    static final String SUMMARY_MARKER = "MI-SUMMARY: ";
    static final String UPDATE_MARKER = "MI-UPDATE: ";
    static final String STATUS_MARKER = "MI-STATUS: ";
    static final String COMMANDER_MARKER = "MI-COMMANDER: ";
    private static final String TABLE = "incident";
    private static final String FIELDS = "sys_id,number,short_description,priority,state,major_incident_state,assigned_to,proposed_by,proposed_on,business_impact,"
            + "opened_at,resolved_at,closed_at,sys_updated_on,work_notes";
    private static final DateTimeFormatter SN_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private final ServiceNowClient client;
    private final String apiPath;
    private final String groupSuffix;
    private final ZoneId instanceZone;
    private final ZoneId appZone = ZoneId.systemDefault();

    public ServiceNowMajorIncidentStore(ServiceNowClient client,
                                        @Value("${icc.itsm.servicenow.major-incident-api:}") String apiPath,
                                        @Value("${icc.itsm.servicenow.group-suffix:}") String groupSuffix,
                                        @Value("${icc.itsm.servicenow.timezone:America/Los_Angeles}") String instanceTimezone) {
        this.client = client;
        this.apiPath = apiPath == null ? "" : apiPath.trim().replaceAll("/+$", "");
        this.groupSuffix = groupSuffix == null ? "" : groupSuffix.trim();
        this.instanceZone = ZoneId.of(instanceTimezone);
    }

    // ---------------------------------------------------------------- reading

    @Override
    public Optional<MajorIncidentRecord> find(String sysId) {
        // an incident that is not (or no longer) an accepted major incident is not a major incident of ICC
        return client.getById(TABLE, sysId, FIELDS)
                .filter(row -> "accepted".equals(ServiceNowClient.valueOf(row.get("major_incident_state"))))
                .map(this::toRecord);
    }

    @Override
    public PageResult list(Filter filter, int page, int size) {
        QueryResult result = client.queryPage(TABLE, queryFor(filter), FIELDS, size, page * size);
        return new PageResult(result.rows().stream().map(this::toRecord).toList(), result.total());
    }

    @Override
    public List<TimelineRecord> timeline(String sysId) {
        Map<String, Object> row = client.getById(TABLE, sysId, "work_notes")
                .orElseThrow(() -> new ServiceNowException(Kind.NOT_FOUND, 404, "ServiceNow has no incident " + sysId, null));
        return entriesOf(row.get("work_notes")).stream()
                .map(this::toTimeline)
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(TimelineRecord::time))
                .toList();
    }

    @Override
    public Map<MajorIncidentStatus, Long> countByStatus() {
        Map<MajorIncidentStatus, Long> counts = new EnumMap<>(MajorIncidentStatus.class);
        client.countBy(TABLE, iccScope() + "^major_incident_state=accepted", "state").forEach((value, count) -> {
            MajorIncidentStatus status = statusOf(value);
            if (status != null) {
                counts.merge(status, count, Long::sum);
            }
        });
        return counts;
    }

    // ---------------------------------------------------------------- writing

    @Override
    public MajorIncidentRecord declare(String incidentSysId, Declaration declaration, String author) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("business_impact", declaration.impactSummary());
        if (declaration.proposedBySn() != null && !declaration.proposedBySn().isBlank()) {
            body.put("proposed_by", declaration.proposedBySn());
        }
        client.callApi(HttpMethod.POST, apiBase() + "/" + incidentSysId + "/declare", body);
        writeNote(incidentSysId, author, SUMMARY_MARKER + declaration.summary());
        if (declaration.commanderSn() != null && !declaration.commanderSn().isBlank()) {
            writeNote(incidentSysId, author, COMMANDER_MARKER + declaration.commanderSn());
        }
        return find(incidentSysId).orElseThrow(() -> new ServiceNowException(Kind.NOT_FOUND, 404, "ServiceNow has no major incident " + incidentSysId, null));
    }

    @Override
    public void addTimeline(String sysId, String author, TimelineEntryType type, String text) {
        writeNote(sysId, author, (type == TimelineEntryType.STATUS_CHANGE ? STATUS_MARKER : UPDATE_MARKER) + text);
    }

    private void writeNote(String sysId, String author, String text) {
        String line = author == null || author.isBlank() ? text : "[" + author.trim() + "] " + text;
        client.update(TABLE, sysId, Map.of("work_notes", line));
    }

    // ---------------------------------------------------------------- queries

    /** ICC's incidents: the ones of a group of ICC. */
    String iccScope() {
        return groupSuffix.isEmpty() ? "assignment_groupISNOTEMPTY" : "assignment_group.nameENDSWITH" + groupSuffix;
    }

    /** ICC's major incidents: an incident of ICC that ServiceNow has accepted as a major incident. */
    String queryFor(Filter filter) {
        String query = iccScope() + "^major_incident_state=accepted";
        if (filter.status() != null) {
            query += switch (filter.status()) {
                case DECLARED -> "^state=1";
                case MITIGATING -> "^stateIN2,3";
                case RESOLVED -> "^state=6";
                case CLOSED -> "^stateIN7,8";
            };
        }
        return query + "^ORDERBYDESCsys_created_on";
    }

    private String apiBase() {
        if (apiPath.isEmpty()) {
            throw new ServiceNowException(Kind.BAD_REQUEST, 0,
                    "The path of the major incident API is not set: put SERVICENOW_MAJOR_INCIDENT_API in .env (the path servicenow/create-major-incident-api.js printed)", null);
        }
        return apiPath;
    }

    // ---------------------------------------------------------------- mapping

    /** New is DECLARED, In Progress and On Hold are MITIGATING, Resolved is RESOLVED, Closed and Canceled are CLOSED. */
    static MajorIncidentStatus statusOf(String serviceNowState) {
        String name = StateMapping.incidentStateName(serviceNowState);
        if (name == null) {
            return null;
        }
        return switch (name) {
            case "NEW" -> MajorIncidentStatus.DECLARED;
            case "IN_PROGRESS", "ON_HOLD" -> MajorIncidentStatus.MITIGATING;
            case "RESOLVED" -> MajorIncidentStatus.RESOLVED;
            case "CLOSED", "CANCELLED" -> MajorIncidentStatus.CLOSED;
            default -> null;
        };
    }

    MajorIncidentRecord toRecord(Map<String, Object> row) {
        MajorIncidentStatus status = statusOf(ServiceNowClient.valueOf(row.get("state")));
        String summary = null;
        String notedCommander = null;
        for (JournalParser.Entry entry : entriesOf(row.get("work_notes"))) {
            if (entry.body().startsWith(SUMMARY_MARKER)) {
                summary = entry.body().substring(SUMMARY_MARKER.length()).strip();   // entries come newest first: the last one found is the oldest
            }
            if (entry.body().startsWith(COMMANDER_MARKER)) {
                notedCommander = entry.body().substring(COMMANDER_MARKER.length()).strip();
            }
        }
        // The commander is whoever works on the incident; until someone does, the one chosen when it was declared.
        String assignee = blankToNull(ServiceNowClient.valueOf(row.get("assigned_to")));
        String title = text(row.get("short_description"));
        LocalDateTime opened = toTime(row.get("opened_at"));
        LocalDateTime declared = toTime(row.get("proposed_on"));
        return new MajorIncidentRecord(
                ServiceNowClient.sysId(row),
                ServiceNowClient.valueOf(row.get("number")),
                title,
                summary == null || summary.isBlank() ? title : summary,
                text(row.get("business_impact")),
                status == null ? MajorIncidentStatus.DECLARED : status,
                number(row.get("priority"), 4),
                assignee != null ? assignee : notedCommander,
                blankToNull(ServiceNowClient.valueOf(row.get("proposed_by"))),
                declared != null ? declared : opened,
                toTime(row.get("resolved_at")),
                toTime(row.get("closed_at")));
    }

    private List<JournalParser.Entry> entriesOf(Object workNotes) {
        return JournalParser.parse(ServiceNowClient.displayOf(workNotes), instanceZone, appZone);
    }

    private Optional<TimelineRecord> toTimeline(JournalParser.Entry entry) {
        if (entry.body().startsWith(UPDATE_MARKER)) {
            return Optional.of(new TimelineRecord(entry.time(), entry.author(), TimelineEntryType.UPDATE, entry.body().substring(UPDATE_MARKER.length()).strip()));
        }
        if (entry.body().startsWith(STATUS_MARKER)) {
            return Optional.of(new TimelineRecord(entry.time(), entry.author(), TimelineEntryType.STATUS_CHANGE, entry.body().substring(STATUS_MARKER.length()).strip()));
        }
        return Optional.empty();   // a work note that is not part of the war room
    }

    /** ServiceNow keeps date and time in UTC (the stored value); the application shows its own zone. */
    private LocalDateTime toTime(Object field) {
        String value = ServiceNowClient.valueOf(field);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), SN_TIME).atZone(UTC).withZoneSameInstant(appZone).toLocalDateTime();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(Object field) {
        String value = ServiceNowClient.valueOf(field);
        return value == null ? "" : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static int number(Object field, int fallback) {
        try {
            return Integer.parseInt(ServiceNowClient.valueOf(field).trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
