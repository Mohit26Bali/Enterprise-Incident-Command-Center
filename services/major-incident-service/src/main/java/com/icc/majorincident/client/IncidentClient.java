package com.icc.majorincident.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * The Major Incident service's view of the Incident service (ARCHITECTURE: Major Incident calls Incident, one way).
 * The caller's token is added by common-lib's Feign interceptor.
 */
@FeignClient(name = "incident-service")
public interface IncidentClient {

    @GetMapping("/internal/incidents/{id}")
    IncidentDto get(@PathVariable("id") Long id);

    @PutMapping("/internal/incidents/{id}/major-incident-link")
    void linkMajorIncident(@PathVariable("id") Long id, @RequestBody LinkRequest request);

    /** The incident follows the status of its major incident (D48): IN_PROGRESS (with the commander), RESOLVED (with notes) or CLOSED. */
    @PostMapping("/internal/incidents/{id}/major-move")
    IncidentDto move(@PathVariable("id") Long id, @RequestBody MoveRequest request);

    /** ICC's ids for incidents ServiceNow names, each key written sys_id:number (only with the incidents in ServiceNow). */
    @GetMapping("/internal/incidents/ids")
    List<IncidentKey> ids(@RequestParam("key") List<String> keys);

    record IncidentDto(Long id, String number, String shortDescription, int priority, String state,
                       Long majorIncidentId, String sysId) {
    }

    record MoveRequest(String target, String assigneeSn, String notes) {
    }

    record IncidentKey(String sysId, Long id) {
    }

    record LinkRequest(Long majorIncidentId) {
    }
}
