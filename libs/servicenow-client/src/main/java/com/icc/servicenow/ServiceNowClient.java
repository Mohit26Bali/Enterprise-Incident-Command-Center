package com.icc.servicenow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import java.util.LinkedHashMap;
import org.springframework.http.HttpMethod;

/**
 * A small client for ServiceNow's Table API: create a record, update a record, find one record by a field.
 * It uses Spring's own RestClient and Basic authentication with the integration user.
 *
 * Every failure becomes a ServiceNowException with a kind (see there), so the callers never read HTTP details.
 * No other class of the project talks to ServiceNow (hard rule 6).
 */
public class ServiceNowClient {

    private static final String TABLE_PATH = "/api/now/table/{table}";
    private static final String STATS_PATH = "/api/now/stats/{table}";
    /** What this instance answers when it refuses a value such as an unknown close code or caller (observed 2026-11-24). */
    private static final String REJECTED_VALUE_MARKER = "IP may not be null";

    private final RestClient http;
    private final ObjectMapper json = new ObjectMapper();

    public ServiceNowClient(RestClient http) {
        this.http = http;
    }

    /** The normal way to build it: timeouts and the Basic login come from the configuration. */
    public static ServiceNowClient create(ServiceNowConfig config) {
        HttpClient jdk = HttpClient.newBuilder().connectTimeout(config.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(config.readTimeout());
        String login = config.username() + ":" + config.password();
        RestClient client = RestClient.builder()
                .baseUrl(config.baseUrl().replaceAll("/+$", ""))
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder().encodeToString(login.getBytes(StandardCharsets.UTF_8)))
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
        return new ServiceNowClient(client);
    }

    /** POST: creates a record and returns it as ServiceNow answers (it includes sys_id and number). */
    public Map<String, Object> create(String table, Map<String, ?> fields) {
        String body = call(() -> http.post()
                .uri(TABLE_PATH, table)
                .contentType(MediaType.APPLICATION_JSON)
                .body(fields)
                .retrieve()
                .body(String.class));
        return single(body);
    }

    /** PATCH: changes only the fields that are sent. */
    public Map<String, Object> update(String table, String sysId, Map<String, ?> fields) {
        String body = call(() -> http.patch()
                .uri(TABLE_PATH + "/{sysId}", table, sysId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(fields)
                .retrieve()
                .body(String.class));
        return single(body);
    }

    /** GET: the first record whose field has this value, if any. */
    public Optional<Map<String, Object>> findOne(String table, String field, String value) {
        String body = call(() -> http.get()
                .uri(uriBuilder -> uriBuilder.path(TABLE_PATH)
                        .queryParam("sysparm_query", "{query}")
                        .queryParam("sysparm_limit", "1")
                        .build(Map.of("table", table, "query", field + "=" + value)))
                .retrieve()
                .body(String.class));
        List<Map<String, Object>> rows = list(body);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Finds the record that carries our correlation id. This is what makes a retry safe: before creating a record again,
     * the sync asks whether ServiceNow already has it (D9).
     */
    public Optional<Map<String, Object>> findByCorrelationId(String table, String correlationId) {
        return findOne(table, "correlation_id", correlationId);
    }

    /**
     * GET: all records that match an encoded query (for example "user=abc123"), up to the limit. Every field comes with
     * its stored value and its display value (a reference such as a group shows the group's name), see displayOf.
     */
    public List<Map<String, Object>> query(String table, String encodedQuery, int limit) {
        String body = call(() -> http.get()
                .uri(uriBuilder -> uriBuilder.path(TABLE_PATH)
                        .queryParam("sysparm_query", "{query}")
                        .queryParam("sysparm_limit", String.valueOf(limit))
                        .queryParam("sysparm_display_value", "all")
                        .build(Map.of("table", table, "query", encodedQuery)))
                .retrieve()
                .body(String.class));
        return list(body);
    }

    /**
     * One page of records, with the total number that match. Used by the lists (rule 2: the screens show what ServiceNow holds).
     * fields: the comma separated list of fields to return (null = all). Reference fields come with their display value.
     */
    public QueryResult queryPage(String table, String encodedQuery, String fields, int limit, int offset) {
        ResponseEntity<String> response = callEntity(() -> http.get()
                .uri(uriBuilder -> {
                    var builder = uriBuilder.path(TABLE_PATH)
                            .queryParam("sysparm_query", "{query}")
                            .queryParam("sysparm_limit", String.valueOf(limit))
                            .queryParam("sysparm_offset", String.valueOf(offset))
                            .queryParam("sysparm_display_value", "all");
                    if (fields != null) {
                        builder = builder.queryParam("sysparm_fields", fields);
                    }
                    return builder.build(Map.of("table", table, "query", encodedQuery == null ? "" : encodedQuery));
                })
                .retrieve()
                .toEntity(String.class));
        List<Map<String, Object>> rows = list(response.getBody());
        String total = response.getHeaders().getFirst("X-Total-Count");
        long count = rows.size();
        if (total != null) {
            try {
                count = Long.parseLong(total.trim());
            } catch (NumberFormatException ignored) {
                // keep the size of the page
            }
        }
        return new QueryResult(rows, count);
    }

    /** One record by its sys_id, with display values (null fields = all). Empty if ServiceNow has no such record. */
    public Optional<Map<String, Object>> getById(String table, String sysId, String fields) {
        try {
            String body = call(() -> http.get()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path(TABLE_PATH + "/{sysId}")
                                .queryParam("sysparm_display_value", "all");
                        if (fields != null) {
                            builder = builder.queryParam("sysparm_fields", fields);
                        }
                        return builder.build(Map.of("table", table, "sysId", sysId));
                    })
                    .retrieve()
                    .body(String.class));
            return Optional.of(single(body));
        } catch (ServiceNowException e) {
            if (e.kind() == ServiceNowException.Kind.NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** How many records match (the Aggregate API: ServiceNow counts, nothing is read). */
    public long count(String table, String encodedQuery) {
        String body = call(() -> http.get()
                .uri(uriBuilder -> uriBuilder.path(STATS_PATH)
                        .queryParam("sysparm_count", "true")
                        .queryParam("sysparm_query", "{query}")
                        .build(Map.of("table", table, "query", encodedQuery == null ? "" : encodedQuery)))
                .retrieve()
                .body(String.class));
        try {
            return json.readTree(body).path("result").path("stats").path("count").asLong(0);
        } catch (JsonProcessingException e) {
            throw new ServiceNowException(ServiceNowException.Kind.SERVER_ERROR, 0, "ServiceNow answered something we cannot read: " + e.getMessage(), e);
        }
    }

    /** How many records match, per value of a field (for example per state). Keys are the stored values ("1", "2" ...). */
    public Map<String, Long> countBy(String table, String encodedQuery, String field) {
        String body = call(() -> http.get()
                .uri(uriBuilder -> uriBuilder.path(STATS_PATH)
                        .queryParam("sysparm_count", "true")
                        .queryParam("sysparm_group_by", field)
                        .queryParam("sysparm_query", "{query}")
                        .build(Map.of("table", table, "query", encodedQuery == null ? "" : encodedQuery)))
                .retrieve()
                .body(String.class));
        Map<String, Long> counts = new LinkedHashMap<>();
        try {
            for (JsonNode group : json.readTree(body).path("result")) {
                String value = group.path("groupby_fields").path(0).path("value").asText("");
                counts.put(value, group.path("stats").path("count").asLong(0));
            }
        } catch (JsonProcessingException e) {
            throw new ServiceNowException(ServiceNowException.Kind.SERVER_ERROR, 0, "ServiceNow answered something we cannot read: " + e.getMessage(), e);
        }
        return counts;
    }

    /**
     * Calls an API of the instance that is not the Table API, for example the Scripted REST API "ICC Problem Actions" (D44), and returns
     * its "result". The path is the whole path (/api/<namespace>/icc_problem/<id>/actions). A refusal of such an API is a plain message
     * of its own: 409 (a rule said no) is RULE_REFUSED, 400 is BAD_REQUEST, 404 is NOT_FOUND, and the text is the API's reason, as it is.
     */
    public Map<String, Object> callApi(HttpMethod method, String path, Map<String, ?> body) {
        try {
            RestClient.RequestBodySpec request = http.method(method).uri(uriBuilder -> uriBuilder.path(path).build());
            if (body != null) {
                request = request.contentType(MediaType.APPLICATION_JSON).body(body);   // a GET sends no body
            }
            return single(request.retrieve().body(String.class));
        } catch (RestClientResponseException e) {
            throw translateApi(e);
        } catch (ResourceAccessException e) {
            throw new ServiceNowException(ServiceNowException.Kind.UNREACHABLE, 0,
                    "ServiceNow did not answer (a free instance sleeps after a while: open it in a browser to wake it). " + e.getMessage(), e);
        }
    }

    /** The answer of a custom API: its own reason is the message. */
    private ServiceNowException translateApi(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        String said = serviceNowMessage(e.getResponseBodyAsString());
        return switch (status) {
            case 409 -> new ServiceNowException(ServiceNowException.Kind.RULE_REFUSED, status, said, e);
            case 400 -> new ServiceNowException(ServiceNowException.Kind.BAD_REQUEST, status, said, e);
            case 404 -> new ServiceNowException(ServiceNowException.Kind.NOT_FOUND, status, said, e);
            default -> translate(e);
        };
    }

    /**
     * Does ServiceNow accept the login this client was built with? Used for a person's own login (rule 6): it makes
     * one small read. 401 means a wrong password; 403 means the password is right but this person may not read
     * that table, which still proves who they are. Any other failure (instance asleep, error) is thrown.
     */
    public boolean canAuthenticate() {
        try {
            call(() -> http.get()
                    .uri(uriBuilder -> uriBuilder.path(TABLE_PATH)
                            .queryParam("sysparm_limit", "1")
                            .queryParam("sysparm_fields", "sys_id")
                            .build(Map.of("table", "sys_user")))
                    .retrieve()
                    .body(String.class));
            return true;
        } catch (ServiceNowException e) {
            if (e.kind() == ServiceNowException.Kind.UNAUTHORIZED) {
                return false;
            }
            if (e.kind() == ServiceNowException.Kind.FORBIDDEN) {
                return true;
            }
            throw e;
        }
    }

    // ---- reading what ServiceNow answers ----

    /** The sys_id of a record. */
    public static String sysId(Map<String, Object> record) {
        return valueOf(record.get("sys_id"));
    }

    /** A field as text. A reference field comes as an object with a "value" (the sys_id): this returns that value. */
    public static String valueOf(Object field) {
        if (field == null) {
            return null;
        }
        if (field instanceof Map<?, ?> map) {
            Object value = map.get("value");
            return value == null ? null : String.valueOf(value);
        }
        return String.valueOf(field);
    }

    /** The text a person would see for a field: for a reference, the name (a group's name); otherwise the value itself. */
    public static String displayOf(Object field) {
        if (field instanceof Map<?, ?> map) {
            Object display = map.get("display_value");
            if (display != null && !String.valueOf(display).isBlank()) {
                return String.valueOf(display);
            }
        }
        return valueOf(field);
    }

    // ---- internals ----

    private String call(Supplier<String> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            throw translate(e);
        } catch (ResourceAccessException e) {
            throw new ServiceNowException(ServiceNowException.Kind.UNREACHABLE, 0,
                    "ServiceNow did not answer (a free instance sleeps after a while: open it in a browser to wake it). " + e.getMessage(), e);
        }
    }

    private ResponseEntity<String> callEntity(Supplier<ResponseEntity<String>> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            throw translate(e);
        } catch (ResourceAccessException e) {
            throw new ServiceNowException(ServiceNowException.Kind.UNREACHABLE, 0,
                    "ServiceNow did not answer (a free instance sleeps after a while: open it in a browser to wake it). " + e.getMessage(), e);
        }
    }

    private ServiceNowException translate(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        String said = serviceNowMessage(e.getResponseBodyAsString());
        ServiceNowException.Kind kind;
        String message;
        String rule = businessRuleMessage(said);
        if (rule != null && (status == 403 || status == 400)) {
            return new ServiceNowException(ServiceNowException.Kind.RULE_REFUSED, status, rule, e);
        }
        if (status == 401) {
            kind = ServiceNowException.Kind.UNAUTHORIZED;
            message = "ServiceNow refused the integration user (401): wrong password, locked, or it must reset its password. " + said;
        } else if (status == 403) {
            kind = ServiceNowException.Kind.FORBIDDEN;
            message = "The integration user is not allowed to do this (403): a role or an access rule is missing. " + said;
        } else if (status == 404) {
            kind = ServiceNowException.Kind.NOT_FOUND;
            message = "ServiceNow does not have that record or table (404). " + said;
        } else if (status >= 500 && said.contains(REJECTED_VALUE_MARKER)) {
            kind = ServiceNowException.Kind.REJECTED_VALUE;
            message = "ServiceNow refused a value. It answers HTTP " + status + " \"" + REJECTED_VALUE_MARKER + "\" for an unknown close code or caller:"
                    + " check that the resolution code is one of the ten allowed values and that the caller exists. ServiceNow said: " + said;
        } else if (status >= 500) {
            kind = ServiceNowException.Kind.SERVER_ERROR;
            message = "ServiceNow had an error (" + status + "). " + said;
        } else {
            kind = ServiceNowException.Kind.BAD_REQUEST;
            message = "ServiceNow refused the request (" + status + "). " + said;
        }
        return new ServiceNowException(kind, status, message, e);
    }

    /**
     * ServiceNow answers "Operation against file 'incident' was aborted by Business Rule 'ICC: ...'. Error Message 'the reason'"
     * when a business rule stops a change. Returns the reason (or the whole text when there is no reason), or null when the
     * error is not a business rule at all.
     */
    static String businessRuleMessage(String said) {
        if (said == null) {
            return null;
        }
        // Seen on the instance on 2026-11-28: its own data policy ("fields are mandatory") and its access rule on a Closed incident
        // refuse a change with a 403 too. They are refusals of the workflow, not a missing permission of the integration user.
        int policy = said.indexOf("Data Policy Exception");
        if (policy >= 0) {
            String text = said.substring(policy + "Data Policy Exception".length()).replaceFirst("^\\s*:", "");
            return text.replaceAll("\\s+", " ").replaceAll("[)\\s]+$", "").trim();
        }
        if (said.contains("ACL Exception") && said.contains("Update Failed due to security constraints")) {
            return "ServiceNow does not allow this change (the incident is probably closed, and a closed incident is read-only; otherwise a role of the integration user is missing).";
        }
        if (!said.contains("aborted by Business Rule")) {
            return null;
        }
        int at = said.indexOf("Error Message '");
        if (at < 0) {
            return said;
        }
        String reason = said.substring(at + "Error Message '".length());
        int end = reason.lastIndexOf('\'');
        return (end > 0 ? reason.substring(0, end) : reason).trim();
    }

    /** The text of ServiceNow's error body: {"error":{"message":"...","detail":"..."},"status":"failure"}. */
    private String serviceNowMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode error = json.readTree(body).path("error");
            String message = error.path("message").asText("");
            String detail = error.path("detail").asText("");
            String both = detail.isBlank() ? message : message + " (" + detail + ")";
            return both.isBlank() ? body : both;
        } catch (JsonProcessingException e) {
            return body;
        }
    }

    private Map<String, Object> single(String body) {
        try {
            JsonNode result = json.readTree(body).path("result");
            return json.convertValue(result, new TypeReference<Map<String, Object>>() { });
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new ServiceNowException(ServiceNowException.Kind.SERVER_ERROR, 0, "ServiceNow answered something we cannot read: " + e.getMessage(), e);
        }
    }

    private List<Map<String, Object>> list(String body) {
        try {
            JsonNode result = json.readTree(body).path("result");
            return json.convertValue(result, new TypeReference<List<Map<String, Object>>>() { });
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new ServiceNowException(ServiceNowException.Kind.SERVER_ERROR, 0, "ServiceNow answered something we cannot read: " + e.getMessage(), e);
        }
    }
}
