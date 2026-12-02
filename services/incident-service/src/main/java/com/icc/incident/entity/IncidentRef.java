package com.icc.incident.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * A key, not a copy (D44, teacher's rule 5): the number ICC uses for an incident of ServiceNow. The screens, the other services
 * (Major Incident, RCA, Dashboard) and the audit trail refer to an incident by this id. The incident itself is read from ServiceNow.
 * majorIncidentId is ICC's own data: the link to the major incident that covers this incident.
 */
@Entity
@Table(name = "incident_ref")
public class IncidentRef {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sysId;
    private String number;
    private Long majorIncidentId;

    @Column(insertable = false, updatable = false)
    private LocalDateTime createdAt;

    protected IncidentRef() {
    }

    public IncidentRef(String sysId, String number) {
        this.sysId = sysId;
        this.number = number;
    }

    public Long getId() {
        return id;
    }

    public String getSysId() {
        return sysId;
    }

    public String getNumber() {
        return number;
    }

    public Long getMajorIncidentId() {
        return majorIncidentId;
    }

    public void setMajorIncidentId(Long majorIncidentId) {
        this.majorIncidentId = majorIncidentId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
