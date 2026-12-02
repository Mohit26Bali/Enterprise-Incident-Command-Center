package com.icc.incident.controller;

import com.icc.incident.dto.IncidentKey;
import com.icc.incident.service.IncidentKeyService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Service-to-service endpoint (the gateway has no route for /internal). Only when the incidents are in ServiceNow. */
@RestController
@RequestMapping("/internal/incidents")
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class InternalIncidentKeyController {

    private final IncidentKeyService service;

    public InternalIncidentKeyController(IncidentKeyService service) {
        this.service = service;
    }

    /** The literal path wins over /{id}. Keys are sys_id:number, comma separated. */
    @GetMapping("/ids")
    @PreAuthorize("hasAnyRole('SUPPORT_ENGINEER', 'ADMIN')")
    public List<IncidentKey> ids(@RequestParam("key") List<String> keys) {
        return service.idsOf(keys);
    }
}
