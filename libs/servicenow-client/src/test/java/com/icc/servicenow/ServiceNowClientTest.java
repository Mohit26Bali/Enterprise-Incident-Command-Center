package com.icc.servicenow;

import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The client is tested against a mock of the Table API (D9): no live instance, no password. */
class ServiceNowClientTest {

    private static final String BASE = "https://dev1.service-now.com";

    private MockRestServiceServer server;
    private ServiceNowClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE).defaultHeader("Authorization", "Basic dGVzdDp0ZXN0");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ServiceNowClient(builder.build());
    }

    private static String error(String message, String detail) {
        return "{\"error\":{\"message\":\"" + message + "\",\"detail\":\"" + detail + "\"},\"status\":\"failure\"}";
    }

    // ----------------------------------------------------------------- reading a list, and a person's login

    @Test
    void query_asksForTheMatchingRecords_withTheirDisplayValues() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("sysparm_query=user%3Dabc")))
                .andExpect(method(org.springframework.http.HttpMethod.GET))
                .andRespond(withSuccess("{\"result\":[{\"group\":{\"value\":\"g1\",\"display_value\":\"Network_eicc\"}}]}", MediaType.APPLICATION_JSON));

        List<Map<String, Object>> rows = client.query("sys_user_grmember", "user=abc", 50);

        assertEquals(1, rows.size());
        assertEquals("Network_eicc", ServiceNowClient.displayOf(rows.get(0).get("group")));
        assertEquals("g1", ServiceNowClient.valueOf(rows.get(0).get("group")));
    }

    @Test
    void displayOf_aPlainValueIsItself_andNullIsNull() {
        assertEquals("abc", ServiceNowClient.displayOf("abc"));
        assertEquals(null, ServiceNowClient.displayOf(null));
    }

    @Test
    void canAuthenticate_isTrue_whenServiceNowAnswers() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/sys_user")))
                .andRespond(withSuccess("{\"result\":[]}", MediaType.APPLICATION_JSON));

        assertTrue(client.canAuthenticate());
    }

    @Test
    void canAuthenticate_isTrue_whenThePasswordIsRightButTheTableIsForbidden() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/sys_user")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body(error("User Not Authorized", "no read")));

        assertTrue(client.canAuthenticate());
    }

    @Test
    void canAuthenticate_isFalse_forAWrongPassword() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/sys_user")))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON).body(error("User Not Authenticated", "bad")));

        assertFalse(client.canAuthenticate());
    }

    @Test
    void canAuthenticate_throws_whenServiceNowHasAnError() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/sys_user")))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).contentType(MediaType.APPLICATION_JSON).body(error("boom", "x")));

        assertThrows(ServiceNowException.class, () -> client.canAuthenticate());
    }

    // ----------------------------------------------------------------- pages, one record, counts (D44)

    @Test
    void queryPage_returnsTheRows_andTheTotalFromTheHeader() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("sysparm_offset=20")))
                .andExpect(method(org.springframework.http.HttpMethod.GET))
                .andRespond(withSuccess("{\"result\":[{\"number\":{\"value\":\"INC0010005\",\"display_value\":\"INC0010005\"}}]}", MediaType.APPLICATION_JSON)
                        .headers(headersWithTotal("137")));

        QueryResult page = client.queryPage("incident", "state=2", "number", 20, 20);

        assertEquals(1, page.rows().size());
        assertEquals(137L, page.total());
    }

    @Test
    void queryPage_withoutATotalHeader_usesTheSizeOfThePage() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident")))
                .andRespond(withSuccess("{\"result\":[{\"a\":\"1\"},{\"a\":\"2\"}]}", MediaType.APPLICATION_JSON));

        assertEquals(2L, client.queryPage("incident", "", null, 20, 0).total());
    }

    @Test
    void getById_returnsTheRecord_orEmptyWhenThereIsNone() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident/abc123")))
                .andRespond(withSuccess("{\"result\":{\"sys_id\":{\"value\":\"abc123\"}}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident/missing")))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(error("No Record found", "x")));

        assertTrue(client.getById("incident", "abc123", null).isPresent());
        assertTrue(client.getById("incident", "missing", null).isEmpty());
    }

    @Test
    void count_asksTheAggregateApi() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/stats/incident")))
                .andExpect(queryParam("sysparm_count", "true"))
                .andRespond(withSuccess("{\"result\":{\"stats\":{\"count\":\"72\"}}}", MediaType.APPLICATION_JSON));

        assertEquals(72L, client.count("incident", "state=1"));
    }

    @Test
    void countBy_returnsOneCountPerValue() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("sysparm_group_by=state")))
                .andRespond(withSuccess("{\"result\":[{\"groupby_fields\":[{\"field\":\"state\",\"value\":\"1\"}],\"stats\":{\"count\":\"14\"}},"
                        + "{\"groupby_fields\":[{\"field\":\"state\",\"value\":\"2\"}],\"stats\":{\"count\":\"20\"}}]}", MediaType.APPLICATION_JSON));

        Map<String, Long> counts = client.countBy("incident", "", "state");

        assertEquals(14L, counts.get("1"));
        assertEquals(20L, counts.get("2"));
    }

    @Test
    void aBusinessRuleRefusal_isARuleRefusal_withTheReasonOfTheRule() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident/abc")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body(error("Operation against file 'incident' was aborted by Business Rule 'ICC: cancel only from New, In Progress or On Hold'. Error Message 'Only a New, In Progress or On Hold incident can be cancelled.'", "x")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.update("incident", "abc", Map.of("state", "8")));

        assertEquals(Kind.RULE_REFUSED, e.kind());
        assertEquals("Only a New, In Progress or On Hold incident can be cancelled.", e.getMessage());
    }

    @Test
    void theDataPolicyOfTheInstance_isARuleRefusal_withTheMissingFields() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident/abc")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body(error("Operation Failed", "Data Policy Exception:         The following fields are mandatory: Resolution code, Resolution notes")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.update("incident", "abc", Map.of("state", "6")));

        assertEquals(Kind.RULE_REFUSED, e.kind());
        assertEquals("The following fields are mandatory: Resolution code, Resolution notes", e.getMessage());
    }

    @Test
    void theAccessRuleOnAClosedIncident_isARuleRefusal_notAMissingPermission() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident/abc")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body(error("Operation Failed", "ACL Exception Update Failed due to security constraints")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.update("incident", "abc", Map.of("comments", "late")));

        assertEquals(Kind.RULE_REFUSED, e.kind());
        assertTrue(e.getMessage().contains("closed"));
    }

    // ----------------------------------------------------------------- an API of the instance that is not the Table API (D44)

    @Test
    void callApi_get_returnsTheResultOfTheApi() {
        server.expect(requestTo(BASE + "/api/2261903/icc_problem/abc/actions"))
                .andExpect(method(GET))
                .andRespond(withSuccess("{\"result\":{\"state\":\"102\",\"actions\":[\"CONFIRM\",\"CANCEL\"]}}", MediaType.APPLICATION_JSON));

        Map<String, Object> result = client.callApi(org.springframework.http.HttpMethod.GET, "/api/2261903/icc_problem/abc/actions", null);

        assertEquals("102", result.get("state"));
        assertEquals(List.of("CONFIRM", "CANCEL"), result.get("actions"));
    }

    @Test
    void callApi_post_sendsTheBodyAsJson() {
        server.expect(requestTo(BASE + "/api/2261903/icc_problem/abc/ASSESS"))
                .andExpect(method(POST))
                .andExpect(header("Authorization", "Basic dGVzdDp0ZXN0"))
                .andExpect(content().json("{\"assigned_to\":\"u-sai\"}"))
                .andRespond(withSuccess("{\"result\":{\"state\":\"102\"}}", MediaType.APPLICATION_JSON));

        assertEquals("102", client.callApi(POST, "/api/2261903/icc_problem/abc/ASSESS", Map.of("assigned_to", "u-sai")).get("state"));
    }

    @Test
    void callApi_aRuleThatSaysNo_isARuleRefusal_withTheReasonAsItIs() {
        server.expect(requestTo(BASE + "/api/2261903/icc_problem/abc/ASSESS"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"message\":\"Assigned to is required to assess a problem\",\"detail\":\"\"},\"status\":\"failure\"}"));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.callApi(POST, "/api/2261903/icc_problem/abc/ASSESS", Map.of()));

        assertEquals(Kind.RULE_REFUSED, e.kind());
        assertEquals("Assigned to is required to assess a problem", e.getMessage());
    }

    @Test
    void callApi_badInputAndAMissingRecord_haveTheirOwnKinds() {
        server.expect(requestTo(BASE + "/api/2261903/icc_problem/abc/FIX"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body(error("Fix notes are required", "")));
        server.expect(requestTo(BASE + "/api/2261903/icc_problem/nope/actions"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(error("There is no problem nope", "")));

        ServiceNowException bad = assertThrows(ServiceNowException.class, () -> client.callApi(POST, "/api/2261903/icc_problem/abc/FIX", Map.of()));
        ServiceNowException missing = assertThrows(ServiceNowException.class, () -> client.callApi(GET, "/api/2261903/icc_problem/nope/actions", null));

        assertEquals(Kind.BAD_REQUEST, bad.kind());
        assertEquals("Fix notes are required", bad.getMessage());
        assertEquals(Kind.NOT_FOUND, missing.kind());
    }

    @Test
    void callApi_whenTheInstanceIsDown_isAnUnreachableFailure() {
        server.expect(requestTo(BASE + "/api/2261903/icc_problem/abc/actions")).andRespond(withException(new IOException("connection refused")));

        assertEquals(Kind.UNREACHABLE, assertThrows(ServiceNowException.class,
                () -> client.callApi(GET, "/api/2261903/icc_problem/abc/actions", null)).kind());
    }

    @Test
    void anOrdinaryForbidden_isStillForbidden() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/table/incident/abc")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body(error("User Not Authorized", "no write")));

        assertEquals(Kind.FORBIDDEN, assertThrows(ServiceNowException.class, () -> client.update("incident", "abc", Map.of("state", "8"))).kind());
    }

    @Test
    void count_whenServiceNowIsDown_isAnUnreachableFailure() {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/now/stats/incident")))
                .andRespond(withException(new IOException("connection refused")));

        assertEquals(Kind.UNREACHABLE, assertThrows(ServiceNowException.class, () -> client.count("incident", "")).kind());
    }

    private static org.springframework.http.HttpHeaders headersWithTotal(String total) {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.add("X-Total-Count", total);
        return headers;
    }

    // ----------------------------------------------------------------- create and update

    @Test
    void create_postsTheFieldsAsJson_withTheLogin_andReturnsTheRecord() {
        server.expect(requestTo(BASE + "/api/now/table/incident"))
                .andExpect(method(POST))
                .andExpect(header("Authorization", "Basic dGVzdDp0ZXN0"))
                .andExpect(content().json("{\"short_description\":\"Switch down\",\"impact\":\"1\",\"correlation_id\":\"icc-12\"}"))
                .andRespond(withSuccess("{\"result\":{\"sys_id\":\"abc123\",\"number\":\"INC0010005\"}}", MediaType.APPLICATION_JSON));

        Map<String, Object> created = client.create("incident",
                Map.of("short_description", "Switch down", "impact", "1", "correlation_id", "icc-12"));

        assertEquals("abc123", ServiceNowClient.sysId(created));
        assertEquals("INC0010005", created.get("number"));
        server.verify();
    }

    @Test
    void update_patchesOnlyTheSentFields_ofThatRecord() {
        server.expect(requestTo(BASE + "/api/now/table/incident/abc123"))
                .andExpect(method(PATCH))
                .andExpect(content().json("{\"state\":\"2\"}", true))
                .andRespond(withSuccess("{\"result\":{\"sys_id\":\"abc123\",\"state\":\"2\"}}", MediaType.APPLICATION_JSON));

        Map<String, Object> updated = client.update("incident", "abc123", Map.of("state", "2"));

        assertEquals("2", updated.get("state"));
        server.verify();
    }

    // ----------------------------------------------------------------- find (the retry guard)

    @Test
    void findByCorrelationId_asksForOneRecordWithThatId() {
        server.expect(requestTo(startsWith(BASE + "/api/now/table/incident?")))
                .andExpect(method(GET))
                // The "=" inside the query value is sent as %3D; ServiceNow decodes it.
                .andExpect(queryParam("sysparm_query", "correlation_id%3Dicc-12"))
                .andExpect(queryParam("sysparm_limit", "1"))
                .andRespond(withSuccess("{\"result\":[{\"sys_id\":\"abc123\",\"number\":\"INC0010005\"}]}", MediaType.APPLICATION_JSON));

        Optional<Map<String, Object>> found = client.findByCorrelationId("incident", "icc-12");

        assertTrue(found.isPresent());
        assertEquals("abc123", ServiceNowClient.sysId(found.get()));
        server.verify();
    }

    @Test
    void findOne_whenNothingMatches_isEmpty() {
        server.expect(requestTo(startsWith(BASE + "/api/now/table/sys_user?")))
                .andRespond(withSuccess("{\"result\":[]}", MediaType.APPLICATION_JSON));

        assertFalse(client.findOne("sys_user", "email", "nobody@icc.com").isPresent());
    }

    // ----------------------------------------------------------------- errors become clear exceptions

    @Test
    void anUnknownLogin_isUnauthorized_andNotWorthRetrying() {
        server.expect(requestTo(BASE + "/api/now/table/incident")).andRespond(
                withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON).body(error("User Not Authenticated", "Required to provide Auth information")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.create("incident", Map.of("a", "b")));

        assertEquals(Kind.UNAUTHORIZED, e.kind());
        assertEquals(401, e.status());
        assertFalse(e.isWorthRetrying());
        assertTrue(e.getMessage().contains("User Not Authenticated"));
    }

    @Test
    void aMissingRole_isForbidden() {
        server.expect(requestTo(BASE + "/api/now/table/problem")).andRespond(
                withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body(error("Operation Failed", "ACL Exception Insert Failed due to security constraints")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.create("problem", Map.of("a", "b")));

        assertEquals(Kind.FORBIDDEN, e.kind());
    }

    @Test
    void aMissingRecord_isNotFound() {
        server.expect(requestTo(BASE + "/api/now/table/incident/zzz")).andRespond(
                withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(error("No Record found", "Record does not exist")));

        assertEquals(Kind.NOT_FOUND, assertThrows(ServiceNowException.class, () -> client.update("incident", "zzz", Map.of("a", "b"))).kind());
    }

    @Test
    void theConfusingHttp500_isTranslatedIntoARejectedValue_withAClearMessage() {
        server.expect(requestTo(BASE + "/api/now/table/incident/abc123")).andRespond(
                withStatus(HttpStatus.INTERNAL_SERVER_ERROR).contentType(MediaType.APPLICATION_JSON).body(error("IP may not be null", "")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.update("incident", "abc123", Map.of("close_code", "Solved")));

        assertEquals(Kind.REJECTED_VALUE, e.kind());
        assertFalse(e.isWorthRetrying(), "a wrong value fails the same way every time");
        assertTrue(e.getMessage().contains("close code"), e.getMessage());
    }

    @Test
    void anotherServerError_isWorthRetrying() {
        server.expect(requestTo(BASE + "/api/now/table/incident")).andRespond(
                withStatus(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON).body(error("Service Unavailable", "")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.create("incident", Map.of("a", "b")));

        assertEquals(Kind.SERVER_ERROR, e.kind());
        assertTrue(e.isWorthRetrying());
    }

    @Test
    void anotherClientError_isABadRequest() {
        server.expect(requestTo(BASE + "/api/now/table/incident")).andRespond(
                withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body(error("Invalid field", "")));

        assertEquals(Kind.BAD_REQUEST, assertThrows(ServiceNowException.class, () -> client.create("incident", Map.of("a", "b"))).kind());
    }

    @Test
    void aSleepingInstance_isUnreachable_andWorthRetrying() {
        server.expect(requestTo(BASE + "/api/now/table/incident")).andRespond(withException(new IOException("Connection refused")));

        ServiceNowException e = assertThrows(ServiceNowException.class, () -> client.create("incident", Map.of("a", "b")));

        assertEquals(Kind.UNREACHABLE, e.kind());
        assertEquals(0, e.status());
        assertTrue(e.isWorthRetrying());
    }

    // ----------------------------------------------------------------- small helpers

    @Test
    void valueOf_readsAReferenceField_andAPlainField() {
        assertEquals("u1", ServiceNowClient.valueOf(Map.of("link", "https://x/api/now/table/sys_user/u1", "value", "u1")));
        assertEquals("New", ServiceNowClient.valueOf("New"));
        assertNull(ServiceNowClient.valueOf(null));
    }

    @Test
    void theConfigNeverShowsThePassword() {
        ServiceNowConfig config = new ServiceNowConfig("https://dev1.service-now.com", "icc.integration", "s3cret-password");

        assertFalse(config.toString().contains("s3cret-password"));
        assertTrue(config.toString().contains("icc.integration"));
    }
}
