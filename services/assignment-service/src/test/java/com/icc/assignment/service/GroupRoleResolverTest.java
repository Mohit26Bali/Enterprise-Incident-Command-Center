package com.icc.assignment.service;

import com.icc.assignment.service.GroupRoleResolver.Resolved;
import com.icc.common.jwt.Role;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Groups of ServiceNow to a role in ICC (D43, teacher's rules 6 and 7). */
class GroupRoleResolverTest {

    private final GroupRoleResolver resolver = new GroupRoleResolver("_eicc");
    private final Map<String, Long> teams = Map.of("Service Desk", 1L, "Network", 2L, "Database", 3L, "Applications", 4L);

    @Test
    void aTeamGroup_makesAnEngineerOfThatTeam() {
        Optional<Resolved> resolved = resolver.resolve(List.of("Network_eicc"), teams);

        assertEquals(Role.SUPPORT_ENGINEER, resolved.orElseThrow().role());
        assertEquals(2L, resolved.orElseThrow().teamId());
    }

    @Test
    void theAdministratorsGroup_makesAnAdmin_withNoTeam() {
        Resolved resolved = resolver.resolve(List.of("Administrators_eicc"), teams).orElseThrow();

        assertEquals(Role.ADMIN, resolved.role());
        assertEquals(null, resolved.teamId());
    }

    @Test
    void theEmployeesGroup_makesAnEmployee() {
        assertEquals(Role.EMPLOYEE, resolver.resolve(List.of("Employees_eicc"), teams).orElseThrow().role());
    }

    @Test
    void inSeveralGroups_theHighestRoleWins() {
        assertEquals(Role.ADMIN, resolver.resolve(List.of("Employees_eicc", "Network_eicc", "Administrators_eicc"), teams).orElseThrow().role());
        assertEquals(Role.SUPPORT_ENGINEER, resolver.resolve(List.of("Employees_eicc", "Database_eicc"), teams).orElseThrow().role());
    }

    @Test
    void theInstancesOwnGroups_giveNoRole() {
        // "Network" and "Database" exist in every ServiceNow instance; they are not ours (no suffix).
        assertTrue(resolver.resolve(List.of("Network", "Database", "Administrators"), teams).isEmpty());
    }

    @Test
    void aPersonInNoGroup_hasNoRole() {
        assertTrue(resolver.resolve(List.of(), teams).isEmpty());
    }

    @Test
    void anOurGroupThatIsNoTeam_andNoSpecialGroup_hasNoRole() {
        assertTrue(resolver.resolve(List.of("Cafeteria_eicc"), teams).isEmpty());
    }

    @Test
    void theSuffixIsMatchedWithoutCase() {
        assertEquals(2L, resolver.resolve(List.of("Network_EICC"), teams).orElseThrow().teamId());
    }

    @Test
    void withNoSuffix_theGroupNamesAreUsedAsTheyAre() {
        GroupRoleResolver plain = new GroupRoleResolver("");

        assertEquals(2L, plain.resolve(List.of("Network"), teams).orElseThrow().teamId());
        assertEquals(Role.ADMIN, plain.resolve(List.of("Administrators"), teams).orElseThrow().role());
    }
}
