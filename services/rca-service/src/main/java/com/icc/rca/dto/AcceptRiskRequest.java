package com.icc.rca.dto;

import jakarta.validation.constraints.Size;

/**
 * Accepting the risk: a workaround is required when it was applied (as in ServiceNow). With the problems in ServiceNow, the reason for
 * accepting the risk is required too (ServiceNow's "risk accepted reason"); the local store ignores it.
 */
public record AcceptRiskRequest(
        boolean workaroundApplied,
        @Size(max = 4000) String workaround,
        @Size(max = 4000) String reason) {
}
