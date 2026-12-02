package com.icc.incident.dto;

/** ICC's numeric id of an incident that ServiceNow names by its sys_id (D48). */
public record IncidentKey(String sysId, Long id) {
}
