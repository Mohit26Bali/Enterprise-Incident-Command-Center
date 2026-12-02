package com.icc.majorincident.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * The number ICC uses for a major incident of ServiceNow (D48, teacher's rule 5). The screens, the links of the incidents and the audit
 * trail refer to a major incident by this id; the major incident itself is read from ServiceNow. It is only a key.
 */
@Entity
@Table(name = "major_incident_ref")
public class MajorIncidentRef {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sysId;
    private String number;

    @Column(insertable = false, updatable = false)
    private LocalDateTime createdAt;

    protected MajorIncidentRef() {
    }

    public MajorIncidentRef(String sysId, String number) {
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

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
