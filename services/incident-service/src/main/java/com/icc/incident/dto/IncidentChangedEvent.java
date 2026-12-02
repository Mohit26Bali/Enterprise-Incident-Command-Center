package com.icc.incident.dto;

import java.time.LocalDateTime;

/**
 * "This incident changed" (D44): what a screen needs to know to read it again. It carries no text of the incident, only its
 * ICC id, its ServiceNow number, its state now and when it changed. The screen then asks for the incident as usual.
 */
public record IncidentChangedEvent(Long id, String number, String state, LocalDateTime at) {
}
