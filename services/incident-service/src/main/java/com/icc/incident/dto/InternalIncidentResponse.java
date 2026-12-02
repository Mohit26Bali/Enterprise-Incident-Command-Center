package com.icc.incident.dto;

/**
 * What other services may know about an incident. The state is plain text, so the other service needs no enum.
 * sysId is the incident's id in ServiceNow (null while the incidents are in the local table): a major incident is that incident (D48).
 */
public record InternalIncidentResponse(Long id, String number, String shortDescription,
                                       int priority, String state, Long majorIncidentId, String sysId) {
}
