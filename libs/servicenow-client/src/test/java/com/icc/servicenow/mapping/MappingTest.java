package com.icc.servicenow.mapping;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MappingTest {

    @Test
    void theReverseMappings_returnOurNames() {
        assertEquals("NEW", StateMapping.incidentStateName("1"));
        assertEquals("IN_PROGRESS", StateMapping.incidentStateName("2"));
        assertEquals("ON_HOLD", StateMapping.incidentStateName("3"));
        assertEquals("RESOLVED", StateMapping.incidentStateName("6"));
        assertEquals("CLOSED", StateMapping.incidentStateName("7"));
        assertEquals("CANCELLED", StateMapping.incidentStateName("8"));
        assertEquals("AWAITING_VENDOR", StateMapping.holdReasonName("4"));
        assertEquals("Access", CategoryMapping.categoryName("password_reset"));
        assertEquals("Other", CategoryMapping.categoryName("inquiry"));
        assertEquals("Network", CategoryMapping.categoryName("network"));
    }

    @Test
    void theReverseMappingsOfAProblem_returnOurNames() {
        assertEquals("NEW", StateMapping.problemStateName("101"));
        assertEquals("ASSESS", StateMapping.problemStateName("102"));
        assertEquals("ROOT_CAUSE_ANALYSIS", StateMapping.problemStateName("103"));
        assertEquals("FIX_IN_PROGRESS", StateMapping.problemStateName("104"));
        assertEquals("RESOLVED", StateMapping.problemStateName("106"));
        assertEquals("CLOSED", StateMapping.problemStateName("107"));
        assertEquals("FIX_APPLIED", StateMapping.problemResolutionName("fix_applied"));
        assertEquals("RISK_ACCEPTED", StateMapping.problemResolutionName("risk_accepted"));
        assertEquals("CANCELED", StateMapping.problemResolutionName("canceled"));
        assertEquals("DUPLICATE", StateMapping.problemResolutionName("duplicate"));
    }

    @Test
    void theReverseMappingsOfAProblem_areForgiving() {
        assertEquals(null, StateMapping.problemStateName("105"));
        assertEquals(null, StateMapping.problemStateName(null));
        assertEquals(null, StateMapping.problemResolutionName(""));
        assertEquals(null, StateMapping.problemResolutionName("something_else"));
    }

    @Test
    void theReverseMappings_areForgiving() {
        assertEquals(null, StateMapping.incidentStateName("5"));
        assertEquals(null, StateMapping.incidentStateName(null));
        assertEquals(null, StateMapping.holdReasonName(""));
        assertEquals("Other", CategoryMapping.categoryName("a category of the instance that we do not use"));
        assertEquals("Other", CategoryMapping.categoryName(null));
    }

    @Test
    void fourCategoriesKeepTheirWord_andTheOtherTwoAreTranslated() {
        assertEquals("hardware", CategoryMapping.category("Hardware"));
        assertEquals("software", CategoryMapping.category("Software"));
        assertEquals("network", CategoryMapping.category("Network"));
        assertEquals("database", CategoryMapping.category("Database"));
        assertEquals("password_reset", CategoryMapping.category("Access"));
        assertEquals("inquiry", CategoryMapping.category("Other"));
    }

    @Test
    void anUnknownCategory_isRefusedWithTheKnownOnes() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CategoryMapping.category("Printing"));
        assertTrue(e.getMessage().contains("Known"));
    }

    @Test
    void subcategories_areLowerCase_exceptTwoSpecialOnes() {
        assertEquals("vpn", CategoryMapping.subcategory("VPN"));
        assertEquals("ip address", CategoryMapping.subcategory("IP Address"));
        assertEquals("email", CategoryMapping.subcategory("Email"));
        assertEquals("os", CategoryMapping.subcategory("Operating System"));
        assertEquals("sql server", CategoryMapping.subcategory("MS SQL Server"));
        assertNull(CategoryMapping.subcategory(null));
        assertNull(CategoryMapping.subcategory(" "));
    }

    @Test
    void incidentStates_matchTheInstanceNumbers() {
        assertEquals("1", StateMapping.incidentState("NEW"));
        assertEquals("2", StateMapping.incidentState("IN_PROGRESS"));
        assertEquals("3", StateMapping.incidentState("ON_HOLD"));
        assertEquals("6", StateMapping.incidentState("RESOLVED"));
        assertEquals("7", StateMapping.incidentState("CLOSED"));
        assertEquals("8", StateMapping.incidentState("CANCELLED"));
    }

    @Test
    void holdReasons_matchTheInstanceNumbers() {
        assertEquals("1", StateMapping.holdReason("AWAITING_CALLER"));
        assertEquals("3", StateMapping.holdReason("AWAITING_PROBLEM"));
        assertEquals("4", StateMapping.holdReason("AWAITING_VENDOR"));
        assertEquals("5", StateMapping.holdReason("AWAITING_CHANGE"));
    }

    @Test
    void problemStates_andResolutions_matchTheInstance() {
        assertEquals("101", StateMapping.problemState("NEW"));
        assertEquals("102", StateMapping.problemState("ASSESS"));
        assertEquals("103", StateMapping.problemState("ROOT_CAUSE_ANALYSIS"));
        assertEquals("104", StateMapping.problemState("FIX_IN_PROGRESS"));
        assertEquals("106", StateMapping.problemState("RESOLVED"));
        assertEquals("107", StateMapping.problemState("CLOSED"));
        assertEquals("fix_applied", StateMapping.problemResolution("FIX_APPLIED"));
        assertEquals("risk_accepted", StateMapping.problemResolution("RISK_ACCEPTED"));
        assertEquals("canceled", StateMapping.problemResolution("CANCELED"));
        assertEquals("duplicate", StateMapping.problemResolution("DUPLICATE"));
    }

    @Test
    void anUnknownState_isRefused() {
        assertThrows(IllegalArgumentException.class, () -> StateMapping.incidentState("DRAFT"));
        assertThrows(IllegalArgumentException.class, () -> StateMapping.problemState("SUBMITTED"));
    }

    @Test
    void theTenCloseCodes_pass_andAnythingElseIsRefusedBeforeTheCall() {
        List<String> ten = List.of("Duplicate", "Known error", "No resolution provided", "Resolved by caller", "Resolved by change",
                "Resolved by problem", "Resolved by request", "Solution provided", "Workaround provided", "User error");
        assertEquals(ten, ResolutionMapping.CLOSE_CODES);
        ten.forEach(code -> assertEquals(code, ResolutionMapping.closeCode(code)));
        assertThrows(IllegalArgumentException.class, () -> ResolutionMapping.closeCode("Solved (Permanently)"));
        assertThrows(IllegalArgumentException.class, () -> ResolutionMapping.closeCode(null));
    }
}
