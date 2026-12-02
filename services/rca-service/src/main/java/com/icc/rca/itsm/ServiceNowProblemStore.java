package com.icc.rca.itsm;

import com.icc.rca.entity.ProblemAction;
import com.icc.rca.entity.ProblemStatus;
import com.icc.rca.entity.ResolutionCode;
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
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The problem data in ServiceNow (D44).
 * <ul>
 *   <li>Reads and plain edits use the Table API with display values.</li>
 *   <li>A problem's state is read-only in ServiceNow, so the nine buttons are pressed through its Scripted REST API "ICC Problem Actions"
 *       (servicenow/create-problem-api.js); the rules of each button live there (rule 3).</li>
 *   <li>ICC's problems are the ones whose correlation id starts with "icc-problem-": ICC gives every problem it creates one, and the
 *       migration gives the same to the problems it moves.</li>
 * </ul>
 */
@Component
public class ServiceNowProblemStore implements ProblemStore {

    static final String CORRELATION_PREFIX = "icc-problem-";
    private static final String TABLE = "problem";
    private static final String FIELDS = "sys_id,number,short_description,description,state,impact,urgency,priority,assigned_to,cause_notes,"
            + "fix_notes,workaround,workaround_applied,resolution_code,close_notes,duplicate_of,reopen_count,opened_at,sys_created_on,"
            + "sys_updated_on,resolved_at,closed_at,opened_by";
    private static final DateTimeFormatter SN_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private final ServiceNowClient client;
    private final String apiPath;
    private final ZoneId appZone = ZoneId.systemDefault();

    public ServiceNowProblemStore(ServiceNowClient client, @Value("${icc.itsm.servicenow.problem-api:}") String apiPath) {
        this.client = client;
        this.apiPath = apiPath == null ? "" : apiPath.trim().replaceAll("/+$", "");
    }

    // ---------------------------------------------------------------- reading

    @Override
    public Optional<ProblemRecord> find(String sysId) {
        return client.getById(TABLE, sysId, FIELDS).map(this::toRecord);
    }

    @Override
    public PageResult list(Filter filter, int page, int size) {
        QueryResult result = client.queryPage(TABLE, queryFor(filter), FIELDS, size, page * size);
        return new PageResult(result.rows().stream().map(this::toRecord).toList(), result.total());
    }

    @Override
    public List<ProblemAction> availableActions(String sysId) {
        Map<String, Object> result = client.callApi(HttpMethod.GET, actionsPath(sysId), null);
        List<ProblemAction> actions = new ArrayList<>();
        if (result.get("actions") instanceof List<?> names) {
            for (Object name : names) {
                try {
                    actions.add(ProblemAction.valueOf(String.valueOf(name)));
                } catch (IllegalArgumentException ignored) {
                    // a button of ServiceNow that ICC does not know: it is not offered
                }
            }
        }
        return actions;
    }

    @Override
    public Map<ProblemStatus, Long> countByStatus() {
        Map<ProblemStatus, Long> counts = new EnumMap<>(ProblemStatus.class);
        client.countBy(TABLE, iccScope(), "state").forEach((value, count) -> {
            String name = StateMapping.problemStateName(value);
            if (name != null) {
                counts.merge(ProblemStatus.valueOf(name), count, Long::sum);
            }
        });
        return counts;
    }

    // ---------------------------------------------------------------- writing

    @Override
    public ProblemRecord create(NewProblem problem) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("short_description", problem.title());
        fields.put("description", problem.description());
        fields.put("impact", String.valueOf(problem.impact()));
        fields.put("urgency", String.valueOf(problem.urgency()));
        fields.put("correlation_id", CORRELATION_PREFIX + UUID.randomUUID());
        if (problem.assignedToSn() != null && !problem.assignedToSn().isBlank()) {
            fields.put("assigned_to", problem.assignedToSn());
        }
        if (problem.openedBySn() != null && !problem.openedBySn().isBlank()) {
            fields.put("opened_by", problem.openedBySn());
        }
        return reload(ServiceNowClient.sysId(client.create(TABLE, fields)));
    }

    @Override
    public ProblemRecord edit(String sysId, ProblemEdit edit) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (edit.impact() != null) {
            fields.put("impact", String.valueOf(edit.impact()));
        }
        if (edit.urgency() != null) {
            fields.put("urgency", String.valueOf(edit.urgency()));
        }
        if (edit.assignedToSn() != null) {
            fields.put("assigned_to", edit.assignedToSn());
        }
        if (edit.causeNotes() != null) {
            fields.put("cause_notes", edit.causeNotes());
        }
        if (edit.fixNotes() != null) {
            fields.put("fix_notes", edit.fixNotes());
        }
        if (edit.workaround() != null) {
            fields.put("workaround", edit.workaround());
        }
        if (!fields.isEmpty()) {
            client.update(TABLE, sysId, fields);
        }
        return reload(sysId);
    }

    @Override
    public ProblemRecord press(String sysId, ProblemAction action, ActionData data) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (data.assignedToSn() != null) {
            body.put("assigned_to", data.assignedToSn());
        }
        if (data.causeNotes() != null) {
            body.put("cause_notes", data.causeNotes());
        }
        if (data.fixNotes() != null) {
            body.put("fix_notes", data.fixNotes());
        }
        if (data.workaround() != null) {
            body.put("workaround", data.workaround());
        }
        if (data.workaroundApplied() != null) {
            body.put("workaround_applied", data.workaroundApplied());
        }
        if (data.duplicateOfSn() != null) {
            body.put("duplicate_of", data.duplicateOfSn());
        }
        if (data.reason() != null) {
            body.put("close_notes", data.reason());
        }
        client.callApi(HttpMethod.POST, apiBase() + "/" + sysId + "/" + action.name(), body);
        return reload(sysId);
    }

    // ---------------------------------------------------------------- queries

    /** ICC's problems: the ones that carry an ICC correlation id. */
    String iccScope() {
        return "correlation_idSTARTSWITH" + CORRELATION_PREFIX;
    }

    String queryFor(Filter filter) {
        String query = iccScope();
        if (filter.status() != null) {
            query += "^state=" + StateMapping.problemState(filter.status().name());
        }
        if (filter.text() != null && !filter.text().isBlank()) {
            String text = filter.text().trim().replace("^", " ");
            query += "^short_descriptionLIKE" + text + "^ORnumberLIKE" + text;
        }
        return query + "^ORDERBYDESCsys_created_on";
    }

    private String actionsPath(String sysId) {
        return apiBase() + "/" + sysId + "/actions";
    }

    private String apiBase() {
        if (apiPath.isEmpty()) {
            throw new ServiceNowException(Kind.BAD_REQUEST, 0,
                    "The path of the problem API is not set: put SERVICENOW_PROBLEM_API in .env (the path servicenow/create-problem-api.js printed)", null);
        }
        return apiPath;
    }

    // ---------------------------------------------------------------- mapping

    ProblemRecord toRecord(Map<String, Object> row) {
        String statusName = StateMapping.problemStateName(ServiceNowClient.valueOf(row.get("state")));
        String resolutionName = StateMapping.problemResolutionName(ServiceNowClient.valueOf(row.get("resolution_code")));
        LocalDateTime created = toTime(row.get("opened_at"));
        return new ProblemRecord(
                ServiceNowClient.sysId(row),
                ServiceNowClient.valueOf(row.get("number")),
                text(row.get("short_description")),
                text(row.get("description")),
                statusName == null ? ProblemStatus.NEW : ProblemStatus.valueOf(statusName),
                number(row.get("impact"), 3),
                number(row.get("urgency"), 3),
                number(row.get("priority"), 5),
                blankToNull(ServiceNowClient.valueOf(row.get("assigned_to"))),
                blankToNull(ServiceNowClient.valueOf(row.get("cause_notes"))),
                blankToNull(ServiceNowClient.valueOf(row.get("fix_notes"))),
                blankToNull(ServiceNowClient.valueOf(row.get("workaround"))),
                "true".equalsIgnoreCase(String.valueOf(ServiceNowClient.valueOf(row.get("workaround_applied")))),
                resolutionName == null ? null : ResolutionCode.valueOf(resolutionName),
                blankToNull(ServiceNowClient.valueOf(row.get("close_notes"))),
                blankToNull(ServiceNowClient.valueOf(row.get("duplicate_of"))),
                number(row.get("reopen_count"), 0),
                created != null ? created : toTime(row.get("sys_created_on")),
                toTime(row.get("sys_updated_on")),
                toTime(row.get("resolved_at")),
                toTime(row.get("closed_at")),
                blankToNull(ServiceNowClient.valueOf(row.get("opened_by"))));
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

    private ProblemRecord reload(String sysId) {
        return find(sysId).orElseThrow(() -> new ServiceNowException(Kind.NOT_FOUND, 404, "ServiceNow has no problem " + sysId, null));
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
