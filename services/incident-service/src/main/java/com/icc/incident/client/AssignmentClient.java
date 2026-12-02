package com.icc.incident.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * The Incident service's view of the Assignment service (ARCHITECTURE: Incident calls Assignment, one way).
 * The name is the Eureka service name. The caller's token is added by common-lib's Feign interceptor.
 */
@FeignClient(name = "assignment-service")
public interface AssignmentClient {

    @GetMapping("/internal/assignment/resolve")
    ResolveResponse resolve(@RequestParam("category") String category);

    /** The people with these ServiceNow ids (D44): ICC's numeric id and the name of each. A person ICC does not know is left out. */
    @GetMapping("/internal/assignment/users")
    List<InternalUser> usersBySn(@RequestParam("sn") List<String> serviceNowIds);

    /** Every person ICC knows, for the names (the same list the screens use). */
    @GetMapping("/api/users")
    List<UserSummary> users();

    @GetMapping("/api/teams")
    List<TeamDto> teams();

    record InternalUser(Long id, String sn, String fullName, String email, String role, Long teamId) {
    }

    record UserSummary(Long id, String fullName, String role, Long teamId) {
    }

    record ResolveResponse(Long teamId) {
    }

    record TeamDto(Long id, String name, String description) {
    }
}
