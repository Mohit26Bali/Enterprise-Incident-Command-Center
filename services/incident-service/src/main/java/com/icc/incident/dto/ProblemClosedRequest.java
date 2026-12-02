package com.icc.incident.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The RCA service tells an incident that a problem that covers it was closed (D32): the problem's number and its close notes. */
public record ProblemClosedRequest(@NotBlank @Size(max = 20) String problemNumber, @Size(max = 4000) String closeNotes) {
}
