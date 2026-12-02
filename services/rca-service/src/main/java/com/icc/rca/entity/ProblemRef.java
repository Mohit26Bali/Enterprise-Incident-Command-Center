package com.icc.rca.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * A key and what ICC itself knows (D44, teacher's rule 5): the number ICC uses for a problem of ServiceNow. The screens, the corrective
 * actions and the audit trail refer to a problem by this id. The problem itself is read from ServiceNow.
 * ICC's own data on it: the major incident that covers it (until major incidents move too) and the root-cause category, a field that
 * ServiceNow has no column for.
 */
@Entity
@Table(name = "problem_ref")
public class ProblemRef {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sysId;
    private String number;
    private Long majorIncidentId;
    private String rootCauseCategory;

    @Column(insertable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ProblemRef() {
    }

    public ProblemRef(String sysId, String number) {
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

    public String getRootCauseCategory() {
        return rootCauseCategory;
    }

    public void setRootCauseCategory(String rootCauseCategory) {
        this.rootCauseCategory = rootCauseCategory;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
