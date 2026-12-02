package com.icc.majorincident.itsm;

import com.icc.majorincident.entity.MajorIncidentStatus;
import com.icc.majorincident.entity.TimelineEntryType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The one door to the major incident data (D48, teacher's rules 2 and 5): the major incident lives in ServiceNow, and business code asks
 * this port. It never knows which system is behind it (hard rule 6). The adapter is ServiceNowMajorIncidentStore.
 * Declaring is done by ServiceNow itself (its Scripted REST API "ICC Major Incident Actions"): a refusal comes back as a ServiceNowException
 * of the kind RULE_REFUSED (or BAD_REQUEST). Who may declare is decided by the caller of this port, not here.
 */
public interface MajorIncidentStore {

    /**
     * What a person gives when declaring: the summary, the impact, who proposes it and who should command it (ServiceNow sys_ids, may be null).
     * The commander is the incident's assignee once it is being worked on; until then the chosen one is kept as a marked work note.
     */
    record Declaration(String summary, String impactSummary, String proposedBySn, String commanderSn) {

        public Declaration(String summary, String impactSummary, String proposedBySn) {
            this(summary, impactSummary, proposedBySn, null);
        }
    }

    /** What a list asks for: every major incident of ICC, or only those with this status. */
    record Filter(MajorIncidentStatus status) {
    }

    record PageResult(List<MajorIncidentRecord> rows, long total) {
    }

    /** One line of the timeline: a work note of the incident that carries a marker. */
    record TimelineRecord(LocalDateTime time, String author, TimelineEntryType type, String text) {
    }

    /** Declares the incident (its ServiceNow sys_id) a major incident, and keeps the summary. author is the name written with the first timeline line. */
    MajorIncidentRecord declare(String incidentSysId, Declaration declaration, String author);

    Optional<MajorIncidentRecord> find(String sysId);

    PageResult list(Filter filter, int page, int size);

    /** The timeline, oldest first. */
    List<TimelineRecord> timeline(String sysId);

    void addTimeline(String sysId, String author, TimelineEntryType type, String text);

    /** How many ICC major incidents have each status (ServiceNow counts). */
    Map<MajorIncidentStatus, Long> countByStatus();
}
