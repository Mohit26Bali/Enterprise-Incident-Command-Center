package com.icc.rca.itsm;

import com.icc.rca.entity.ProblemAction;
import com.icc.rca.entity.ProblemStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The one door to the problem data (D44, teacher's rules 2 and 5): the problem lives in ServiceNow, and business code asks this port.
 * It never knows which system is behind it (hard rule 6). The adapter is ServiceNowProblemStore.
 * The nine buttons are done by ServiceNow itself (its Scripted REST API "ICC Problem Actions"): which button may be pressed where, and what
 * each one needs, is decided there (rule 3). A refusal comes back as a ServiceNowException of the kind RULE_REFUSED (or BAD_REQUEST).
 * Who may press a button is decided by the caller of this port, not here.
 */
public interface ProblemStore {

    /** A new problem. assignedToSn may be null; with an assignee ServiceNow starts the problem at Assess. */
    record NewProblem(String title, String description, int impact, int urgency, String assignedToSn, String openedBySn) {
    }

    /** Changed fields of a problem; a null stays as it is. Not the state: that is only moved by a button. */
    record ProblemEdit(Integer impact, Integer urgency, String assignedToSn, String causeNotes, String fixNotes, String workaround) {
    }

    /**
     * What a button may need. Only the fields that apply to the button are sent: an assignee (ASSESS), the cause notes, the fix notes
     * and a workaround (FIX), the workaround and whether it was applied (ACCEPT_RISK), the original problem (MARK_DUPLICATE), and the
     * reason (CANCEL: the canceled reason, ACCEPT_RISK: the risk accepted reason).
     */
    record ActionData(String assignedToSn, String causeNotes, String fixNotes, String workaround, Boolean workaroundApplied,
                      String duplicateOfSn, String reason) {

        public static ActionData none() {
            return new ActionData(null, null, null, null, null, null, null);
        }
    }

    record Filter(ProblemStatus status, String text) {
    }

    record PageResult(List<ProblemRecord> rows, long total) {
    }

    ProblemRecord create(NewProblem problem);

    Optional<ProblemRecord> find(String sysId);

    PageResult list(Filter filter, int page, int size);

    ProblemRecord edit(String sysId, ProblemEdit edit);

    /** The buttons the problem has now: asked of ServiceNow, so the rule is written once, there. */
    List<ProblemAction> availableActions(String sysId);

    /** Presses a button. ServiceNow refuses it with the reason when it may not be pressed or something it needs is missing. */
    ProblemRecord press(String sysId, ProblemAction action, ActionData data);

    /** How many ICC problems are in each status (ServiceNow counts). */
    Map<ProblemStatus, Long> countByStatus();
}
