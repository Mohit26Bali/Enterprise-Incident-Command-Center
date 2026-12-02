-- Tables of the RCA service (schema icc_rca).
-- Safe to run on every start: CREATE TABLE IF NOT EXISTS.
-- major_incident_id and incident_id refer to records of other services by id only: no foreign key across schemas.

-- D44: the problem lives in ServiceNow. ICC keeps only a numeric key per problem (the screens, the corrective actions and the audit trail
-- refer to a problem by a number) and what ServiceNow has no column for: the root-cause category and the link to ICC's own major incident.
CREATE TABLE IF NOT EXISTS problem_ref (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    sys_id              VARCHAR(40)  NOT NULL,
    number              VARCHAR(20)  NOT NULL,
    major_incident_id   BIGINT,
    root_cause_category VARCHAR(60),
    created_at          DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_problem_ref_sys_id (sys_id),
    KEY idx_problem_ref_number (number)
);

CREATE TABLE IF NOT EXISTS corrective_action (
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    problem_id  BIGINT      NOT NULL,
    description TEXT        NOT NULL,
    owner_id    BIGINT      NOT NULL,
    due_date    DATE        NOT NULL,
    status      VARCHAR(10) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_action_problem (problem_id)
);

-- Link table: one problem can cover many incidents. Both columns together are the key.
-- (D44) problem_id is the key of the problem (problem_ref.id, or problem.id while the problems are local): no foreign key, because the
-- problem may live in ServiceNow. The same for corrective_action.problem_id.
CREATE TABLE IF NOT EXISTS problem_incident (
    problem_id  BIGINT NOT NULL,
    incident_id BIGINT NOT NULL,
    PRIMARY KEY (problem_id, incident_id)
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
