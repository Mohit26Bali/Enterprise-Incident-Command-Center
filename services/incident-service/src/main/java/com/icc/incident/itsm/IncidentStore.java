package com.icc.incident.itsm;

import com.icc.incident.entity.HoldReason;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.repository.IncidentScope;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The one door to the incident data (D44, teacher's rules 2 and 5): the incident lives in ServiceNow, and business code asks this
 * port. It never knows which system is behind it (hard rule 6). The adapter is ServiceNowIncidentStore.
 * The rules about which state may follow which are ServiceNow's business rules (rule 3); a refusal comes back as a ServiceNowException
 * of the kind RULE_REFUSED. Who may do an action is decided by the caller of this port, not here.
 */
public interface IncidentStore {

    /** A new incident. team is the team's name (the adapter finds ServiceNow's group); the caller is a ServiceNow sys_id. */
    record NewIncident(String shortDescription, String description, String category, String subcategory,
                       int impact, int urgency, String callerSn, String teamName) {
    }

    /** Changed fields of an incident; a null stays as it is. subcategory "" clears it. */
    record IncidentEdit(String shortDescription, String description, String category, String subcategory, Integer impact, Integer urgency) {
    }

    /**
     * A move to another state, with what that move needs. assigneeSn: the person who gets it (null = unchanged, "" = nobody).
     * Resolving needs resolutionCode and resolutionNotes, on hold needs holdReason. A comment is saved in the same call (a reopen needs it).
     */
    record Transition(IncidentState target, HoldReason holdReason, String resolutionCode, String resolutionNotes,
                      String assigneeSn, String comment, boolean commentIsWorkNote, String commentAuthor) {

        public static Transition to(IncidentState target) {
            return new Transition(target, null, null, null, null, null, false, null);
        }

        public Transition withAssignee(String assigneeSn) {
            return new Transition(target, holdReason, resolutionCode, resolutionNotes, assigneeSn, comment, commentIsWorkNote, commentAuthor);
        }

        public Transition withHold(HoldReason reason) {
            return new Transition(target, reason, resolutionCode, resolutionNotes, assigneeSn, comment, commentIsWorkNote, commentAuthor);
        }

        public Transition withResolution(String code, String notes) {
            return new Transition(target, holdReason, code, notes, assigneeSn, comment, commentIsWorkNote, commentAuthor);
        }

        public Transition withComment(String author, String text, boolean workNote) {
            return new Transition(target, holdReason, resolutionCode, resolutionNotes, assigneeSn, text, workNote, author);
        }
    }

    /** What a list asks for. callerSn is used for MINE, assigneeSn and teamName for ASSIGNED, nothing for ALL (every ICC incident). */
    record Filter(IncidentScope scope, String callerSn, String assigneeSn, String teamName, IncidentState state, String text) {
    }

    record PageResult(List<IncidentRecord> rows, long total) {
    }

    /** A comment or a work note. */
    record CommentRecord(LocalDateTime time, String author, boolean workNote, String body) {
    }

    IncidentRecord create(NewIncident incident);

    Optional<IncidentRecord> find(String sysId);

    PageResult list(Filter filter, int page, int size);

    IncidentRecord edit(String sysId, IncidentEdit edit);

    IncidentRecord transition(String sysId, Transition transition);

    /** The incident goes to another team. ServiceNow's rule puts it back to New with nobody assigned. */
    IncidentRecord reassign(String sysId, String teamName);

    void addComment(String sysId, String author, boolean workNote, String body);

    /** Comments and work notes, oldest first. */
    List<CommentRecord> comments(String sysId);

    // ---- counts for the dashboard (ServiceNow counts; ICC incidents only) ----

    Map<IncidentState, Long> countByState();

    Map<Integer, Long> countByPriority();

    /** An ICC incident that changed in ServiceNow lately (by anyone, in ICC or in the portal): only what the screens need to know. */
    record ChangedIncident(String sysId, String number, IncidentState state, String callerSn, LocalDateTime updatedAt) {
    }

    /** The ICC incidents that were updated in the last minutes, oldest first (the live feed, D44). */
    List<ChangedIncident> changedRecently(int minutes);

    /** Priority 1 (Critical) and still open (New, In Progress or On Hold). */
    long countCriticalOpen();

    /** When the ICC incidents of the last days were created. */
    List<LocalDateTime> createdTimes(int days);

    /** When the ICC incidents of the last days were resolved. */
    List<LocalDateTime> resolvedTimes(int days);
}
