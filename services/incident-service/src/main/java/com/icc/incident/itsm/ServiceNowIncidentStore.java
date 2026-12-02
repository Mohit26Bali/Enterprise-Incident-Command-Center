package com.icc.incident.itsm;

import com.icc.incident.entity.HoldReason;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.repository.IncidentScope;
import com.icc.servicenow.JournalParser;
import com.icc.servicenow.QueryResult;
import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import com.icc.servicenow.mapping.CategoryMapping;
import com.icc.servicenow.mapping.ResolutionMapping;
import com.icc.servicenow.mapping.StateMapping;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The incident data in ServiceNow (D44). Only active when icc.incident.store=servicenow.
 * <ul>
 *   <li>Reads use the Table API with display values, writes PATCH only the fields that change.</li>
 *   <li>ServiceNow moves an incident one state at a time, so a move that skips a state is walked (hops).</li>
 *   <li>After a move the record is read back: if ServiceNow did not take the state, the move is reported as refused.</li>
 *   <li>ServiceNow's own business rules (servicenow/create-incident-workflow.js) decide which moves are allowed.</li>
 *   <li>ICC's incidents are the ones whose assignment group ends with the group suffix (decision 1 of D44).</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class ServiceNowIncidentStore implements IncidentStore {

    private static final String TABLE = "incident";
    private static final String FIELDS = "sys_id,number,short_description,description,category,subcategory,impact,urgency,priority,state,"
            + "hold_reason,caller_id,assigned_to,assignment_group,close_code,close_notes,opened_at,sys_created_on,sys_updated_on,resolved_at,closed_at";
    private static final DateTimeFormatter SN_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private final ServiceNowClient client;
    private final String groupSuffix;
    private final ZoneId instanceZone;
    private final ZoneId appZone = ZoneId.systemDefault();
    private final Map<String, String> groupIds = new ConcurrentHashMap<>();

    public ServiceNowIncidentStore(ServiceNowClient client) {
        this(client, "", "America/Los_Angeles");
    }

    @Autowired
    public ServiceNowIncidentStore(ServiceNowClient client,
                                   @Value("${icc.itsm.servicenow.group-suffix:}") String groupSuffix,
                                   @Value("${icc.itsm.servicenow.timezone:America/Los_Angeles}") String instanceTimezone) {
        this.client = client;
        this.groupSuffix = groupSuffix == null ? "" : groupSuffix.trim();
        this.instanceZone = ZoneId.of(instanceTimezone);
    }

    // ---------------------------------------------------------------- reading

    @Override
    public Optional<IncidentRecord> find(String sysId) {
        return client.getById(TABLE, sysId, FIELDS).map(this::toRecord);
    }

    @Override
    public PageResult list(Filter filter, int page, int size) {
        QueryResult result = client.queryPage(TABLE, queryFor(filter), FIELDS, size, page * size);
        return new PageResult(result.rows().stream().map(this::toRecord).toList(), result.total());
    }

    @Override
    public List<CommentRecord> comments(String sysId) {
        Map<String, Object> row = client.getById(TABLE, sysId, "comments,work_notes")
                .orElseThrow(() -> notFound("ServiceNow has no incident " + sysId));
        List<CommentRecord> all = new ArrayList<>();
        for (String field : List.of("comments", "work_notes")) {
            for (JournalParser.Entry entry : JournalParser.parse(ServiceNowClient.displayOf(row.get(field)), instanceZone, appZone)) {
                all.add(new CommentRecord(entry.time(), entry.author(), entry.isWorkNote(), entry.body()));
            }
        }
        all.sort(Comparator.comparing(CommentRecord::time));
        return all;
    }

    // ---------------------------------------------------------------- writing

    @Override
    public IncidentRecord create(NewIncident incident) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("short_description", incident.shortDescription());
        fields.put("description", incident.description());
        fields.put("category", CategoryMapping.category(incident.category()));
        String subcategory = CategoryMapping.subcategory(incident.subcategory());
        if (subcategory != null) {
            fields.put("subcategory", subcategory);
        }
        fields.put("impact", String.valueOf(incident.impact()));
        fields.put("urgency", String.valueOf(incident.urgency()));
        fields.put("caller_id", incident.callerSn());
        fields.put("assignment_group", groupSysId(incident.teamName()));
        String sysId = ServiceNowClient.sysId(client.create(TABLE, fields));
        return reload(sysId);
    }

    @Override
    public IncidentRecord edit(String sysId, IncidentEdit edit) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (edit.shortDescription() != null) {
            fields.put("short_description", edit.shortDescription());
        }
        if (edit.description() != null) {
            fields.put("description", edit.description());
        }
        if (edit.category() != null) {
            fields.put("category", CategoryMapping.category(edit.category()));
        }
        if (edit.subcategory() != null) {
            String subcategory = CategoryMapping.subcategory(edit.subcategory());
            fields.put("subcategory", subcategory == null ? "" : subcategory);
        }
        if (edit.impact() != null) {
            fields.put("impact", String.valueOf(edit.impact()));
        }
        if (edit.urgency() != null) {
            fields.put("urgency", String.valueOf(edit.urgency()));
        }
        if (!fields.isEmpty()) {
            client.update(TABLE, sysId, fields);
        }
        return reload(sysId);
    }

    @Override
    public IncidentRecord transition(String sysId, Transition move) {
        IncidentRecord current = reload(sysId);
        // Checked before anything is sent: ServiceNow answers an unknown close code with a confusing HTTP 500.
        String closeCode = move.target() == IncidentState.RESOLVED ? ResolutionMapping.closeCode(move.resolutionCode()) : null;

        String from = StateMapping.incidentState(current.state().name());
        String to = StateMapping.incidentState(move.target().name());
        List<String> hops = hops(from, to);

        if (hops.isEmpty()) {
            // Same state (for example only the assignee changes): one update with the other fields.
            Map<String, Object> fields = otherFields(move);
            if (!fields.isEmpty()) {
                client.update(TABLE, sysId, fields);
            }
        }
        String position = from;
        for (int i = 0; i < hops.size(); i++) {
            String hop = hops.get(i);
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("state", hop);
            if ("3".equals(hop)) {
                fields.put("hold_reason", StateMapping.holdReason(required(move.holdReason() == null ? null : move.holdReason().name(), "hold reason")));
            } else if ("3".equals(position)) {
                fields.put("hold_reason", "");   // leaving On Hold: the reason goes
            }
            if ("6".equals(hop)) {
                fields.put("close_code", closeCode != null ? closeCode : ResolutionMapping.closeCode(move.resolutionCode()));
                fields.put("close_notes", required(move.resolutionNotes(), "resolution notes"));
            }
            if (i == hops.size() - 1) {
                // Last step: who gets it and the comment, in the same call (a reopen needs its comment in the move itself).
                fields.putAll(otherFields(move));
            }
            client.update(TABLE, sysId, fields);
            position = hop;
        }

        IncidentRecord after = reload(sysId);
        if (after.state() != move.target()) {
            throw new ServiceNowException(Kind.RULE_REFUSED, 0,
                    "ServiceNow did not move the incident to " + move.target() + "; it is " + after.state(), null);
        }
        return after;
    }

    /** The fields of a move that are not the state: who gets the incident, and the comment. */
    private static Map<String, Object> otherFields(Transition move) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (move.assigneeSn() != null) {
            fields.put("assigned_to", move.assigneeSn());   // "" means nobody
        }
        if (move.comment() != null && !move.comment().isBlank()) {
            fields.put(move.commentIsWorkNote() ? "work_notes" : "comments", withAuthor(move.commentAuthor(), move.comment()));
        }
        return fields;
    }

    @Override
    public IncidentRecord reassign(String sysId, String teamName) {
        client.update(TABLE, sysId, Map.of("assignment_group", groupSysId(teamName)));
        return reload(sysId);
    }

    @Override
    public void addComment(String sysId, String author, boolean workNote, String body) {
        client.update(TABLE, sysId, Map.of(workNote ? "work_notes" : "comments", withAuthor(author, body)));
    }

    // ---------------------------------------------------------------- counts

    @Override
    public Map<IncidentState, Long> countByState() {
        Map<IncidentState, Long> counts = new EnumMap<>(IncidentState.class);
        client.countBy(TABLE, iccScope(), "state").forEach((value, count) -> {
            String name = StateMapping.incidentStateName(value);
            if (name != null) {
                counts.merge(IncidentState.valueOf(name), count, Long::sum);
            }
        });
        return counts;
    }

    @Override
    public Map<Integer, Long> countByPriority() {
        Map<Integer, Long> counts = new LinkedHashMap<>();
        client.countBy(TABLE, iccScope(), "priority").forEach((value, count) -> {
            try {
                counts.merge(Integer.parseInt(value), count, Long::sum);
            } catch (NumberFormatException ignored) {
                // a priority we do not know
            }
        });
        return counts;
    }

    @Override
    public List<ChangedIncident> changedRecently(int minutes) {
        // gs.minutesAgoStart is ServiceNow's own clock, so the time zones of the instance, of the user and of this application do not matter.
        String query = iccScope() + "^sys_updated_on>=javascript:gs.minutesAgoStart(" + minutes + ")^ORDERBYsys_updated_on";
        List<ChangedIncident> changed = new ArrayList<>();
        for (Map<String, Object> row : client.queryPage(TABLE, query, "sys_id,number,state,caller_id,sys_updated_on", 200, 0).rows()) {
            LocalDateTime updated = toTime(row.get("sys_updated_on"));
            String stateName = StateMapping.incidentStateName(ServiceNowClient.valueOf(row.get("state")));
            if (updated == null || stateName == null) {
                continue;
            }
            changed.add(new ChangedIncident(ServiceNowClient.sysId(row), ServiceNowClient.valueOf(row.get("number")),
                    IncidentState.valueOf(stateName), blankToNull(ServiceNowClient.valueOf(row.get("caller_id"))), updated));
        }
        return changed;
    }

    @Override
    public long countCriticalOpen() {
        return client.count(TABLE, iccScope() + "^priority=1^stateIN1,2,3");
    }

    @Override
    public List<LocalDateTime> createdTimes(int days) {
        return times(iccScope() + "^sys_created_on>=javascript:gs.daysAgoStart(" + days + ")", "sys_created_on");
    }

    @Override
    public List<LocalDateTime> resolvedTimes(int days) {
        return times(iccScope() + "^resolved_at>=javascript:gs.daysAgoStart(" + days + ")", "resolved_at");
    }

    private List<LocalDateTime> times(String query, String field) {
        List<LocalDateTime> times = new ArrayList<>();
        for (Map<String, Object> row : client.queryPage(TABLE, query, field, 1000, 0).rows()) {
            LocalDateTime time = toTime(row.get(field));
            if (time != null) {
                times.add(time);
            }
        }
        return times;
    }

    // ---------------------------------------------------------------- queries

    /** ICC's incidents: the assignment group ends with the suffix (decision 1 of D44). */
    String iccScope() {
        return groupSuffix.isEmpty() ? "assignment_groupISNOTEMPTY" : "assignment_group.nameENDSWITH" + groupSuffix;
    }

    String queryFor(Filter filter) {
        String common = "";
        if (filter.state() != null) {
            common += "^state=" + StateMapping.incidentState(filter.state().name());
        }
        if (filter.text() != null && !filter.text().isBlank()) {
            String text = filter.text().trim().replace("^", " ");
            common += "^short_descriptionLIKE" + text + "^ORnumberLIKE" + text;
        }
        String order = "^ORDERBYDESCsys_created_on";
        return switch (filter.scope()) {
            case MINE -> "caller_id=" + filter.callerSn() + common + order;
            case ASSIGNED -> {
                String mine = "assigned_to=" + filter.assigneeSn() + common;
                if (filter.teamName() == null) {
                    yield mine + order;
                }
                // Mine, or nobody has it yet and it is in my team's queue: two queries joined with NQ (a new query).
                yield mine + "^NQassigned_toISEMPTY^assignment_group=" + groupSysId(filter.teamName()) + common + order;
            }
            case ALL -> iccScope() + common + order;
        };
    }

    // ---------------------------------------------------------------- mapping

    IncidentRecord toRecord(Map<String, Object> row) {
        String stateName = StateMapping.incidentStateName(ServiceNowClient.valueOf(row.get("state")));
        String holdName = StateMapping.holdReasonName(ServiceNowClient.valueOf(row.get("hold_reason")));
        String group = ServiceNowClient.displayOf(row.get("assignment_group"));
        LocalDateTime created = toTime(row.get("opened_at"));
        return new IncidentRecord(
                ServiceNowClient.sysId(row),
                ServiceNowClient.valueOf(row.get("number")),
                text(row.get("short_description")),
                text(row.get("description")),
                CategoryMapping.categoryName(ServiceNowClient.valueOf(row.get("category"))),
                blankToNull(ServiceNowClient.displayOf(row.get("subcategory"))),
                number(row.get("impact"), 3),
                number(row.get("urgency"), 3),
                number(row.get("priority"), 5),
                stateName == null ? IncidentState.IN_PROGRESS : IncidentState.valueOf(stateName),
                holdName == null ? null : HoldReason.valueOf(holdName),
                blankToNull(ServiceNowClient.valueOf(row.get("caller_id"))),
                blankToNull(ServiceNowClient.valueOf(row.get("assigned_to"))),
                stripSuffix(group),
                blankToNull(ServiceNowClient.valueOf(row.get("close_code"))),
                blankToNull(ServiceNowClient.valueOf(row.get("close_notes"))),
                created != null ? created : toTime(row.get("sys_created_on")),
                toTime(row.get("sys_updated_on")),
                toTime(row.get("resolved_at")),
                toTime(row.get("closed_at")));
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

    private String stripSuffix(String group) {
        if (group == null) {
            return null;
        }
        return !groupSuffix.isEmpty() && group.endsWith(groupSuffix) ? group.substring(0, group.length() - groupSuffix.length()) : group;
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

    private IncidentRecord reload(String sysId) {
        return find(sysId).orElseThrow(() -> notFound("ServiceNow has no incident " + sysId));
    }

    private String groupSysId(String teamName) {
        String name = teamName + groupSuffix;
        return groupIds.computeIfAbsent(name, n -> client.findOne("sys_user_group", "name", n)
                .map(ServiceNowClient::sysId)
                .orElseThrow(() -> notFound("The group " + n + " does not exist in ServiceNow: run servicenow/create-eicc-groups.js")));
    }

    private static String withAuthor(String author, String body) {
        return author == null || author.isBlank() ? body : "[" + author.trim() + "] " + body;
    }

    private static String required(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("A " + what + " is needed for this move");
        }
        return value;
    }

    private static ServiceNowException notFound(String message) {
        return new ServiceNowException(Kind.NOT_FOUND, 404, message, null);
    }

    /** The steps ServiceNow needs to get from the state it is in to the one we want (its state numbers). */
    static List<String> hops(String current, String target) {
        if (target.equals(current)) {
            return List.of();
        }
        return switch (target) {
            case "8" -> List.of("8");
            case "7" -> switch (current) {
                case "6" -> List.of("7");
                case "1", "3" -> List.of("2", "6", "7");
                default -> List.of("6", "7");
            };
            case "6" -> "1".equals(current) || "3".equals(current) ? List.of("2", "6") : List.of("6");
            case "3" -> "1".equals(current) ? List.of("2", "3") : List.of("3");
            default -> List.of(target);
        };
    }
}
