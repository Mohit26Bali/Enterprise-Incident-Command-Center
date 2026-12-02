package com.icc.assignment.controller;

import com.icc.assignment.dto.ResolveResponse;
import com.icc.assignment.service.AssignmentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.icc.assignment.dto.InternalUserResponse;
import com.icc.assignment.service.UserService;
import java.util.List;

/** Service-to-service endpoints. The gateway has no route for /internal, so only other services reach these. */
@RestController
@RequestMapping("/internal/assignment")
public class InternalAssignmentController {

    private final AssignmentService assignmentService;
    private final UserService userService;

    public InternalAssignmentController(AssignmentService assignmentService, UserService userService) {
        this.assignmentService = assignmentService;
        this.userService = userService;
    }

    /** The people with these ServiceNow ids, comma separated (D44). */
    @GetMapping("/users")
    public List<InternalUserResponse> usersBySn(@RequestParam("sn") List<String> serviceNowIds) {
        return userService.usersBySn(serviceNowIds);
    }

    /** The people with these ICC ids, comma separated: the same answer, found the other way round (D44). */
    @GetMapping("/users/by-id")
    public List<InternalUserResponse> usersById(@RequestParam("id") List<Long> ids) {
        return userService.usersById(ids);
    }

    @GetMapping("/resolve")
    public ResolveResponse resolve(@RequestParam String category) {
        return assignmentService.resolveTeam(category);
    }
}
