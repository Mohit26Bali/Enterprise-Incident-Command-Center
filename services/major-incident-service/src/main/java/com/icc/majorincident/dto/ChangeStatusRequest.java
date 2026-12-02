package com.icc.majorincident.dto;

import com.icc.majorincident.entity.MajorIncidentStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The next status, and (when resolving) what was done: the notes go to the incident, which the major incident follows (D48). */
public record ChangeStatusRequest(@NotNull MajorIncidentStatus status, @Size(max = 4000) String resolutionNotes) {
}
