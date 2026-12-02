package com.icc.majorincident.itsm;

import com.icc.majorincident.entity.MajorIncidentStatus;

import java.time.LocalDateTime;

/**
 * A major incident as ServiceNow holds it (D48). ICC keeps no copy: this is read from ServiceNow on every request.
 * It is an incident whose major_incident_state is "accepted". The status is the incident's own state (New is DECLARED, In Progress or
 * On Hold is MITIGATING, Resolved is RESOLVED, Closed or Canceled is CLOSED). The commander is the incident's assignee. The people are
 * ServiceNow ids (sys_id); the service turns them into ICC's numeric ids.
 * summary is read from a marked work note (the incident's own short description is the title of the incident, not of the major incident).
 */
public record MajorIncidentRecord(
        String sysId,
        String number,
        String incidentTitle,
        String summary,
        String impactSummary,
        MajorIncidentStatus status,
        int priority,
        String commanderSn,
        String declaredBySn,
        LocalDateTime declaredAt,
        LocalDateTime resolvedAt,
        LocalDateTime closedAt) {
}
