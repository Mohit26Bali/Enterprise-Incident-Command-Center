package com.icc.incident.itsm;

import com.icc.incident.entity.HoldReason;
import com.icc.incident.entity.IncidentState;

import java.time.LocalDateTime;

/**
 * An incident as ServiceNow holds it (D44). ICC keeps no copy: this is read from ServiceNow on every request.
 * The people are ServiceNow ids (sys_id); the service turns them into ICC's numeric ids and names.
 * priority is ServiceNow's own calculation (its Priority Lookup).
 */
public record IncidentRecord(
        String sysId,
        String number,
        String shortDescription,
        String description,
        String category,
        String subcategory,
        int impact,
        int urgency,
        int priority,
        IncidentState state,
        HoldReason holdReason,
        String callerSn,
        String assignedToSn,
        String teamName,
        String resolutionCode,
        String resolutionNotes,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime resolvedAt,
        LocalDateTime closedAt) {
}
