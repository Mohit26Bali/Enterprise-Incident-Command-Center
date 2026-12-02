-- Tables of the Major Incident service (schema icc_major_incident).
-- Safe to run on every start: CREATE TABLE IF NOT EXISTS.
-- The tables major_incident and timeline_entry of the earlier local store are no longer created or read; where they exist they are left alone.

-- D48: the major incident lives in ServiceNow. ICC keeps only a numeric key per major incident (the screens, the links of the incidents and
-- the audit trail refer to a major incident by a number). The war-room timeline is kept in ServiceNow, as marked work notes of the incident.
CREATE TABLE IF NOT EXISTS major_incident_ref (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    sys_id     VARCHAR(40) NOT NULL,
    number     VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_major_incident_ref_sys_id (sys_id),
    KEY idx_major_incident_ref_number (number)
);

CREATE TABLE IF NOT EXISTS audit_event (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    actor_id       BIGINT,
    action         VARCHAR(60)  NOT NULL,
    entity_type    VARCHAR(40)  NOT NULL,
    entity_id      BIGINT,
    details        VARCHAR(500),
    correlation_id VARCHAR(64),
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_audit_created (created_at)
);
