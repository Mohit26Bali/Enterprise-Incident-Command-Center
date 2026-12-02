package com.icc.assignment.dto;

import com.icc.common.jwt.Role;

/**
 * A person as the other services need them (D44): the numeric id used everywhere in ICC, the ServiceNow sys_id, the name and the
 * place in the organisation. Only for service-to-service calls (the gateway has no route for /internal).
 */
public record InternalUserResponse(Long id, String sn, String fullName, String email, Role role, Long teamId) {
}
