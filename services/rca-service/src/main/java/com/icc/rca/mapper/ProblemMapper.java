package com.icc.rca.mapper;

import com.icc.rca.dto.ActionResponse;
import com.icc.rca.dto.ProblemResponse;
import com.icc.rca.entity.CorrectiveAction;
import com.icc.rca.entity.ProblemAction;
import com.icc.rca.entity.ProblemRef;
import com.icc.rca.itsm.ProblemRecord;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ProblemMapper {

    /** A problem of ServiceNow. The ids are ICC's numeric ids, already looked up by the service (the mapper has no rules). */
    public ProblemResponse fromRecord(ProblemRecord r, ProblemRef ref, List<ProblemAction> actions, Long assignedToId, Long duplicateOfId,
                                      Long createdById) {
        return new ProblemResponse(ref.getId(), r.number(), r.title(), r.description(), r.status(), actions,
                r.causeNotes(), ref.getRootCauseCategory(), r.workaround(), r.fixNotes(),
                r.resolutionCode(), duplicateOfId, r.workaroundApplied(), assignedToId,
                r.impact(), r.urgency(), r.priority(), ref.getMajorIncidentId(), r.reopenCount(),
                createdById, r.createdAt(), r.updatedAt() == null ? r.createdAt() : r.updatedAt(), r.resolvedAt(), r.closedAt());
    }

    public ActionResponse toAction(CorrectiveAction a) {
        return new ActionResponse(a.getId(), a.getProblemId(), a.getDescription(), a.getOwnerId(),
                a.getDueDate(), a.getStatus());
    }
}
