package com.icc.common.jwt;

/**
 * Who is calling, as the token says. sn is the person's ServiceNow sys_id (D44): the services that write to ServiceNow
 * use it as the caller or the assignee. It is null for a person who has not logged in through ServiceNow (local login mode).
 */
public record JwtClaims(Long userId, String username, Role role, Long teamId, String sn) {

    /** A caller without a ServiceNow id (local login, and most tests). */
    public JwtClaims(Long userId, String username, Role role, Long teamId) {
        this(userId, username, role, teamId, null);
    }
}
