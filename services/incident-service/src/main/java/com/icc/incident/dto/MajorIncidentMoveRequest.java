package com.icc.incident.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The Major Incident service moves the incident that is the major incident (D48): to IN_PROGRESS (with the commander as assignee), to
 * RESOLVED (with notes; the code is "Solution provided") or to CLOSED. Only the target is required.
 */
public record MajorIncidentMoveRequest(@NotBlank String target, @Size(max = 100) String assigneeSn, @Size(max = 4000) String notes) {
}
