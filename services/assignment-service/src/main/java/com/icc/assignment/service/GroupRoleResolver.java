package com.icc.assignment.service;

import com.icc.common.jwt.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Turns a person's ServiceNow groups into their role in ICC (D43, teacher's rules 6 and 7).
 * The groups are the ones created by servicenow/create-eicc-groups.js, named like "Network_eicc":
 * <ul>
 *   <li>Administrators_eicc: ADMIN</li>
 *   <li>a team group (Service Desk_eicc, Network_eicc, Database_eicc, Applications_eicc): SUPPORT_ENGINEER of that team</li>
 *   <li>Employees_eicc: EMPLOYEE</li>
 * </ul>
 * A person in several of them gets the highest: ADMIN, then engineer, then employee. A person in none has no role.
 * Only groups that end with the suffix (SERVICENOW_GROUP_SUFFIX, "_eicc") count, so the instance's own groups
 * (Network, Database ...) never give anyone a role here.
 */
@Component
public class GroupRoleResolver {

    private static final String ADMINISTRATORS = "Administrators";
    private static final String EMPLOYEES = "Employees";

    private final String suffix;

    public GroupRoleResolver(@Value("${icc.itsm.servicenow.group-suffix:}") String suffix) {
        this.suffix = suffix == null ? "" : suffix.trim();
    }

    /** The role and, for an engineer, the id of the team. Empty when none of the groups is ours. */
    public Optional<Resolved> resolve(List<String> groupNames, Map<String, Long> teamIdsByName) {
        List<String> names = groupNames.stream()
                .filter(name -> name != null && name.toLowerCase().endsWith(suffix.toLowerCase()))
                .map(name -> name.substring(0, name.length() - suffix.length()).trim())
                .toList();

        if (names.contains(ADMINISTRATORS)) {
            return Optional.of(new Resolved(Role.ADMIN, null));
        }
        for (String name : names) {
            Long teamId = teamIdsByName.get(name);
            if (teamId != null) {
                return Optional.of(new Resolved(Role.SUPPORT_ENGINEER, teamId));
            }
        }
        if (names.contains(EMPLOYEES)) {
            return Optional.of(new Resolved(Role.EMPLOYEE, null));
        }
        return Optional.empty();
    }

    public record Resolved(Role role, Long teamId) {
    }
}
