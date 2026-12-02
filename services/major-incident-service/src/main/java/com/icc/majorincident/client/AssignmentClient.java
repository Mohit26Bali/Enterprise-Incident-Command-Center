package com.icc.majorincident.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * The Major Incident service's view of the Assignment service (ARCHITECTURE: Major Incident calls Assignment, one way; D48).
 * A major incident of ServiceNow knows its people by sys_id, the screens by ICC's numeric id: this client turns one into the other.
 */
@FeignClient(name = "assignment-service")
public interface AssignmentClient {

    /** The people with these ServiceNow ids. A person ICC does not know is left out. */
    @GetMapping("/internal/assignment/users")
    List<InternalUser> usersBySn(@RequestParam("sn") List<String> serviceNowIds);

    /** The people with these ICC ids. */
    @GetMapping("/internal/assignment/users/by-id")
    List<InternalUser> usersById(@RequestParam("id") List<Long> ids);

    /** Every person ICC knows (the same list the screens use), for the names. */
    @GetMapping("/api/users")
    List<UserSummary> users();

    record InternalUser(Long id, String sn, String fullName, String email, String role, Long teamId) {
    }

    record UserSummary(Long id, String fullName, String role, Long teamId) {
    }
}
