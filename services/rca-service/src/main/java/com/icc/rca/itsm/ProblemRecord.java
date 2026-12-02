package com.icc.rca.itsm;

import com.icc.rca.entity.ProblemStatus;
import com.icc.rca.entity.ResolutionCode;

import java.time.LocalDateTime;

/**
 * A problem as ServiceNow holds it (D44). ICC keeps no copy: this is read from ServiceNow on every request.
 * The people are ServiceNow ids (sys_id); the service turns them into ICC's numeric ids. priority is ServiceNow's own calculation.
 * openedBySn is the person who opened it (ICC writes the caller there when it creates a problem).
 * closeNotes is the problem's close_notes field: the canceled reason, the risk accepted reason, or (after a fix) the fix notes.
 */
public record ProblemRecord(
        String sysId,
        String number,
        String title,
        String description,
        ProblemStatus status,
        int impact,
        int urgency,
        int priority,
        String assignedToSn,
        String causeNotes,
        String fixNotes,
        String workaround,
        boolean workaroundApplied,
        ResolutionCode resolutionCode,
        String closeNotes,
        String duplicateOfSn,
        int reopenCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime resolvedAt,
        LocalDateTime closedAt,
        String openedBySn) {
}
