package com.icc.rca.service;

import com.icc.common.audit.AuditService;
import com.icc.common.cache.RememberedValue;
import com.icc.common.error.ApiException;
import com.icc.common.error.BadRequestException;
import com.icc.common.error.ConflictException;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.page.PageResponse;
import com.icc.rca.client.IncidentClient;
import com.icc.rca.client.IncidentClient.ProblemClosedBody;
import com.icc.rca.client.MajorIncidentClient;
import com.icc.rca.dto.AcceptRiskRequest;
import com.icc.rca.dto.ActionResponse;
import com.icc.rca.dto.AddActionRequest;
import com.icc.rca.dto.AssessRequest;
import com.icc.rca.dto.CancelRequest;
import com.icc.rca.dto.CreateProblemRequest;
import com.icc.rca.dto.FixRequest;
import com.icc.rca.dto.MarkDuplicateRequest;
import com.icc.rca.dto.ProblemDetailResponse;
import com.icc.rca.dto.ProblemResponse;
import com.icc.rca.dto.ProblemStatsResponse;
import com.icc.rca.dto.UpdateProblemRequest;
import com.icc.rca.entity.ActionStatus;
import com.icc.rca.entity.CorrectiveAction;
import com.icc.rca.entity.ProblemAction;
import com.icc.rca.entity.ProblemIncident;
import com.icc.rca.entity.ProblemRef;
import com.icc.rca.entity.ProblemStatus;
import com.icc.rca.entity.ResolutionCode;
import com.icc.rca.exception.ServiceNowUnavailableException;
import com.icc.rca.itsm.ProblemRecord;
import com.icc.rca.itsm.ProblemStore;
import com.icc.rca.itsm.ProblemStore.ActionData;
import com.icc.rca.itsm.ProblemStore.Filter;
import com.icc.rca.itsm.ProblemStore.NewProblem;
import com.icc.rca.itsm.ProblemStore.PageResult;
import com.icc.rca.itsm.ProblemStore.ProblemEdit;
import com.icc.rca.mapper.ProblemMapper;
import com.icc.rca.repository.CorrectiveActionRepository;
import com.icc.rca.repository.ProblemIncidentRepository;
import com.icc.servicenow.ServiceNowException;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Problem management (D44, the teacher's rules 2, 3 and 5): the problems live in ServiceNow, there is no other store since D9.
 * <ul>
 *   <li>The problem itself, its six steps and the rules of the nine buttons are in ServiceNow (the Scripted REST API "ICC Problem Actions").
 *       This class asks the ProblemStore, and passes ServiceNow's refusal on as the usual error.</li>
 *   <li>Spring keeps what ServiceNow has no column for: ICC's numeric key of the problem (ProblemRef), the root-cause category, the link to a
 *       major incident, the corrective actions, and the audit trail. The permission of each button is checked by the controller.</li>
 *   <li>The screens get the same answers as from the local ProblemService.</li>
 * </ul>
 * The incidents a problem covers are kept in this service's own link table (problem_incident, keyed by the problem key and the incident key):
 * this ServiceNow instance has no field or table that joins an incident to a problem (found live on 2026-11-28), so it is ICC's own business data.
 * When a problem ends, this service tells each covered incident (D32): one that waits On Hold goes back to work. ServiceNow's own rule does not
 * do it for a normal close; it only acts when a problem is marked as a duplicate (D46), and then it hits every incident awaiting a problem.
 */
@Service
public class ProblemService {

    /** A problem as it is now in ServiceNow, with ICC's key for it. */
    private record Held(ProblemRef ref, ProblemRecord record) {
    }

    private final ProblemStore store;
    private final ProblemRefService refs;
    private final ProblemPeople people;
    private static final Logger log = LoggerFactory.getLogger(ProblemService.class);

    private final CorrectiveActionRepository actionRepository;
    private final ProblemIncidentRepository linkRepository;
    private final IncidentClient incidentClient;
    private final MajorIncidentClient majorIncidentClient;
    private final ProblemMapper mapper;
    private final AuditService auditService;

    /** The counts of ServiceNow for the dashboard, which gives up on a slow answer: the last one is returned while a new one is fetched. */
    private final RememberedValue<Map<ProblemStatus, Long>> counts;

    public ProblemService(ProblemStore store, ProblemRefService refs, ProblemPeople people,
                                    CorrectiveActionRepository actionRepository,
                                    ProblemIncidentRepository linkRepository, IncidentClient incidentClient, MajorIncidentClient majorIncidentClient,
                                    ProblemMapper mapper, AuditService auditService) {
        this.store = store;
        this.refs = refs;
        this.people = people;
        this.actionRepository = actionRepository;
        this.linkRepository = linkRepository;
        this.incidentClient = incidentClient;
        this.majorIncidentClient = majorIncidentClient;
        this.mapper = mapper;
        this.auditService = auditService;
        this.counts = new RememberedValue<>("problem-counts", () -> servicenow(store::countByStatus), Duration.ofSeconds(15), Duration.ofMinutes(5));
    }

    /** Asks ServiceNow for the counts when the service has started, so that the first dashboard does not wait for it. */
    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        counts.refreshInBackground();
    }

    // ------------------------------------------------------------ create, list, get

    public ProblemResponse create(CreateProblemRequest request, JwtClaims caller) {
        List<Long> incidentIds = request.incidentIds().stream().distinct().toList();
        // Every referenced record must exist. fetch... fails with a 404 if it does not.
        incidentIds.forEach(this::fetchIncident);
        if (request.majorIncidentId() != null) {
            fetchMajorIncident(request.majorIncidentId());
        }
        String assignee = people.snOf(request.assignedToId());
        String opener = caller.sn();

        ProblemRecord record = servicenow(() -> store.create(new NewProblem(request.title().trim(), request.description().trim(),
                request.impact() == null ? 3 : request.impact(), request.urgency() == null ? 3 : request.urgency(), assignee, opener)));

        forgetCounts();
        ProblemRef ref = refs.forRecord(record);
        ref.setMajorIncidentId(request.majorIncidentId());
        refs.save(ref);
        incidentIds.forEach(incidentId -> linkRepository.save(new ProblemIncident(ref.getId(), incidentId)));

        auditService.record(caller.userId(), "PROBLEM_CREATED", "PROBLEM", ref.getId(),
                "Covers " + incidentIds.size() + " incident(s), priority " + record.priority());
        return respond(new Held(ref, record), true);
    }

    public PageResponse<ProblemResponse> list(String statusText, int page, int size) {
        PageResult result = servicenow(() -> store.list(new Filter(parseStatus(statusText), null), page, size));
        Map<String, ProblemRef> keys = refs.forRecords(result.rows());

        List<String> sns = new ArrayList<>();
        result.rows().forEach(r -> {
            sns.add(r.assignedToSn());
            sns.add(r.openedBySn());
        });
        Map<String, Long> ids = people.idsOf(sns);

        // The buttons are asked of ServiceNow one problem at a time, so a page does not carry them: only the detail page needs them.
        List<ProblemResponse> items = result.rows().stream()
                .map(r -> mapper.fromRecord(r, keys.get(r.sysId()), List.of(), ids.get(r.assignedToSn()), duplicateId(r), ids.get(r.openedBySn())))
                .toList();
        return new PageResponse<>(items, result.total(), page, size);
    }

    public ProblemDetailResponse get(Long id) {
        Held held = current(id);
        List<Long> incidentIds = linkRepository.findByKeyProblemId(id).stream()
                .map(link -> link.getKey().incidentId())
                .sorted()
                .toList();
        List<ActionResponse> actions = actionRepository.findByProblemIdOrderByIdAsc(id).stream().map(mapper::toAction).toList();
        return new ProblemDetailResponse(respond(held, true), incidentIds, actions);
    }

    // ------------------------------------------------------------ edit the form

    /** Edits to the form fields. Only the fields that are sent change. A closed problem cannot be edited. */
    public ProblemResponse update(Long id, UpdateProblemRequest request, JwtClaims caller) {
        Held held = current(id);
        if (held.record().status() == ProblemStatus.CLOSED) {
            throw new ConflictException("Problem " + held.record().number() + " is CLOSED. Use Re-analyze to reopen it");
        }
        String assignee = people.snOf(request.assignedToId());
        ProblemEdit edit = new ProblemEdit(request.impact(), request.urgency(), assignee,
                request.causeNotes() == null ? null : requireText(request.causeNotes(), "Cause notes"),
                request.fixNotes() == null ? null : requireText(request.fixNotes(), "Fix notes"),
                request.workaround() == null ? null : request.workaround().trim());
        ProblemRecord record = servicenow(() -> store.edit(held.ref().getSysId(), edit));

        if (request.rootCauseCategory() != null) {
            held.ref().setRootCauseCategory(emptyToNull(request.rootCauseCategory()));
            refs.save(held.ref());
        }
        auditService.record(caller.userId(), "PROBLEM_UPDATED", "PROBLEM", id, "Priority " + record.priority());
        return respond(new Held(held.ref(), record), true);
    }

    // ------------------------------------------------------------ the nine actions

    /** NEW to ASSESS. Needs an assignee: sent now, or already on the problem. */
    public ProblemResponse assess(Long id, AssessRequest request, JwtClaims caller) {
        Held held = current(id);
        String assignee = request == null ? null : people.snOf(request.assignedToId());
        if (assignee == null && held.record().assignedToSn() == null) {
            throw new ConflictException("Assigned to is required to assess a problem");
        }
        return press(held, ProblemAction.ASSESS, new ActionData(assignee, null, null, null, null, null, null), caller);
    }

    /** ASSESS to ROOT_CAUSE_ANALYSIS. */
    public ProblemResponse confirm(Long id, JwtClaims caller) {
        return press(current(id), ProblemAction.CONFIRM, ActionData.none(), caller);
    }

    /** ROOT_CAUSE_ANALYSIS to FIX_IN_PROGRESS. Both the cause notes and the fix notes are required. */
    public ProblemResponse fix(Long id, FixRequest request, JwtClaims caller) {
        Held held = current(id);
        String cause = requireText(request.causeNotes(), "Cause notes");
        String fix = requireText(request.fixNotes(), "Fix notes");
        // The category is set on the key first so the answer shows it; it is saved only when ServiceNow accepted the button.
        if (request.rootCauseCategory() != null) {
            held.ref().setRootCauseCategory(emptyToNull(request.rootCauseCategory()));
        }
        ProblemResponse response = press(held, ProblemAction.FIX,
                new ActionData(null, cause, fix, emptyToNull(request.workaround()), null, null, null), caller);
        if (request.rootCauseCategory() != null) {
            refs.save(held.ref());
        }
        return response;
    }

    /** FIX_IN_PROGRESS to RESOLVED. ServiceNow checks that the fix notes are there. */
    public ProblemResponse resolve(Long id, JwtClaims caller) {
        return press(current(id), ProblemAction.RESOLVE, ActionData.none(), caller);
    }

    /** RESOLVED to CLOSED. */
    public ProblemResponse complete(Long id, JwtClaims caller) {
        return press(current(id), ProblemAction.COMPLETE, ActionData.none(), caller);
    }

    /** Closes the problem with RISK_ACCEPTED. The reason is required; so is the workaround text when it was applied. */
    public ProblemResponse acceptRisk(Long id, AcceptRiskRequest request, JwtClaims caller) {
        Held held = current(id);
        boolean applied = request != null && request.workaroundApplied();
        String workaround = request == null ? null : emptyToNull(request.workaround());
        if (applied && workaround == null && held.record().workaround() == null) {
            throw new ConflictException("Describe the workaround when it has been applied");
        }
        String reason = request == null ? null : emptyToNull(request.reason());
        if (reason == null) {
            throw new BadRequestException("A risk accepted reason is required");
        }
        return press(held, ProblemAction.ACCEPT_RISK, new ActionData(null, null, null, workaround, applied, null, reason), caller);
    }

    /**
     * Closes the problem as a copy of another one. The original must exist, must not be this problem and must not be a duplicate itself.
     */
    public ProblemResponse markDuplicate(Long id, MarkDuplicateRequest request, JwtClaims caller) {
        Held held = current(id);
        if (request.duplicateOfId().equals(id)) {
            throw new BadRequestException("A problem cannot be a duplicate of itself");
        }
        Held original = current(request.duplicateOfId());
        if (original.record().resolutionCode() == ResolutionCode.DUPLICATE) {
            throw new ConflictException("Problem " + original.record().number() + " is itself a duplicate. Choose the original");
        }
        ProblemResponse response = press(held, ProblemAction.MARK_DUPLICATE,
                new ActionData(null, null, null, null, null, original.ref().getSysId(), null), caller);

        // The incidents linked here are linked to the original too (a duplicate does not tell its incidents: they now wait on the original).
        Set<Long> already = new HashSet<>();
        linkRepository.findByKeyProblemId(original.ref().getId()).forEach(link -> already.add(link.getKey().incidentId()));
        for (ProblemIncident link : linkRepository.findByKeyProblemId(id)) {
            if (!already.contains(link.getKey().incidentId())) {
                linkRepository.save(new ProblemIncident(original.ref().getId(), link.getKey().incidentId()));
            }
        }
        return response;
    }

    /** Closes the problem with CANCELED. The reason is required. */
    public ProblemResponse cancel(Long id, CancelRequest request, JwtClaims caller) {
        Held held = current(id);
        String reason = request == null ? null : emptyToNull(request.reason());
        if (reason == null) {
            throw new BadRequestException("A canceled reason is required");
        }
        return press(held, ProblemAction.CANCEL, new ActionData(null, null, null, null, null, null, reason), caller);
    }

    /** Back to ROOT_CAUSE_ANALYSIS (from RESOLVED or CLOSED the ending is undone, as ServiceNow does it). */
    public ProblemResponse reAnalyze(Long id, JwtClaims caller) {
        return press(current(id), ProblemAction.RE_ANALYZE, ActionData.none(), caller);
    }

    // --------------------------------------------------------- corrective actions (ICC's own data)

    public ActionResponse addAction(Long id, AddActionRequest request, JwtClaims caller) {
        Held held = current(id);
        if (held.record().status() == ProblemStatus.CLOSED) {
            throw new ConflictException("Problem " + held.record().number() + " is CLOSED. No more actions can be added");
        }
        CorrectiveAction action = actionRepository.save(new CorrectiveAction(id,
                request.description().trim(), request.ownerId(), request.dueDate()));

        auditService.record(caller.userId(), "ACTION_ADDED", "PROBLEM", id, "Owner " + request.ownerId() + ", due " + request.dueDate());
        return mapper.toAction(action);
    }

    @Transactional
    public ActionResponse updateAction(Long problemId, Long actionId, ActionStatus status, JwtClaims caller) {
        refs.byId(problemId);
        CorrectiveAction action = actionRepository.findById(actionId)
                .filter(found -> found.getProblemId().equals(problemId))
                .orElseThrow(() -> new NotFoundException("Corrective action", actionId));
        action.setStatus(status);

        auditService.record(caller.userId(), "ACTION_STATUS_CHANGED", "PROBLEM", problemId, "Action " + actionId + " is " + status);
        return mapper.toAction(action);
    }

    public ProblemStatsResponse stats() {
        Map<ProblemStatus, Long> found = counts.get();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        long total = 0;
        long open = 0;
        for (ProblemStatus status : ProblemStatus.values()) {
            Long count = found.get(status);
            if (count != null) {
                byStatus.put(status.name(), count);
                total += count;
                if (status != ProblemStatus.CLOSED) {
                    open += count;
                }
            }
        }
        return new ProblemStatsResponse(total, open, actionRepository.countByStatus(ActionStatus.OPEN), byStatus);
    }

    // ---- helpers ----

    /** ICC's own change shows in the counts at once; a change made in the portal shows within about half a minute. */
    private void forgetCounts() {
        counts.forget();
    }

    /** Presses the button in ServiceNow, then does what ICC adds: closes the open corrective actions and writes the audit line. */
    private ProblemResponse press(Held held, ProblemAction action, ActionData data, JwtClaims caller) {
        ProblemStatus from = held.record().status();
        ProblemRecord record = servicenow(() -> store.press(held.ref().getSysId(), action, data));
        forgetCounts();

        String extra = "";
        if (record.status() == ProblemStatus.CLOSED) {
            int closed = closeOpenActions(held.ref().getId());
            extra = ". " + (record.resolutionCode() == null ? "" : "Code " + record.resolutionCode() + ". ") + closed + " open action(s) marked DONE"
                    + notifyIncidents(held.ref(), record);
        }
        auditService.record(caller.userId(), "PROBLEM_" + action.name(), "PROBLEM", held.ref().getId(),
                from + " to " + record.status() + extra);
        return respond(new Held(held.ref(), record), true);
    }

    /**
     * Tells every incident the problem covers that it was closed, so an incident waiting on hold goes back to work (D32). A duplicate does
     * not tell: its incidents now wait on the original, which is still open. A failed call never stops the closing: the problem is already
     * decided, so the failure is written to the log and the audit line, and the others are still told.
     */
    private String notifyIncidents(ProblemRef ref, ProblemRecord record) {
        if (record.resolutionCode() == ResolutionCode.DUPLICATE) {
            return "";
        }
        String notes = record.closeNotes() != null ? record.closeNotes() : record.fixNotes();
        ProblemClosedBody body = new ProblemClosedBody(record.number(), notes);
        int told = 0;
        int failed = 0;
        for (ProblemIncident link : linkRepository.findByKeyProblemId(ref.getId())) {
            try {
                incidentClient.problemClosed(link.getKey().incidentId(), body);
                told++;
            } catch (RuntimeException e) {
                failed++;
                log.warn("Could not tell incident {} that problem {} was closed: {}", link.getKey().incidentId(), record.number(), e.getMessage());
            }
        }
        return ". " + told + " incident(s) told" + (failed == 0 ? "" : ", " + failed + " failed");
    }

    /** Like ServiceNow's cascade: a closed problem has no open actions left. */
    private int closeOpenActions(Long problemId) {
        int closed = 0;
        for (CorrectiveAction corrective : actionRepository.findByProblemIdOrderByIdAsc(problemId)) {
            if (corrective.getStatus() == ActionStatus.OPEN) {
                corrective.setStatus(ActionStatus.DONE);
                actionRepository.save(corrective);
                closed++;
            }
        }
        return closed;
    }

    /** The problem with this ICC id, as it is in ServiceNow now. A key without a problem (deleted in ServiceNow) is a 404 too. */
    private Held current(Long id) {
        ProblemRef ref = refs.byId(id);
        ProblemRecord record = servicenow(() -> store.find(ref.getSysId()))
                .orElseThrow(() -> new NotFoundException("Problem", id));
        return new Held(ref, record);
    }

    private ProblemResponse respond(Held held, boolean withActions) {
        ProblemRecord r = held.record();
        List<ProblemAction> actions = withActions ? servicenow(() -> store.availableActions(r.sysId())) : List.of();
        return mapper.fromRecord(r, held.ref(), actions, people.idOf(r.assignedToSn()), duplicateId(r), people.idOf(r.openedBySn()));
    }

    /** ICC's id of the original problem of a duplicate, or null. */
    private Long duplicateId(ProblemRecord record) {
        if (record.duplicateOfSn() == null) {
            return null;
        }
        return servicenow(() -> store.find(record.duplicateOfSn())).map(original -> refs.forRecord(original).getId()).orElse(null);
    }

    private <T> T servicenow(Supplier<T> call) {
        try {
            return call.get();
        } catch (ServiceNowException e) {
            // A refusal is an answer for the screen, not an error of ICC, but the reason is written down so it can be found afterwards.
            log.warn("ServiceNow answered {} ({}): {}", e.status(), e.kind(), e.getMessage());
            throw translate(e);
        }
    }

    private static ApiException translate(ServiceNowException e) {
        return switch (e.kind()) {
            case RULE_REFUSED -> new ConflictException(e.getMessage());
            case NOT_FOUND -> new NotFoundException(e.getMessage());
            case REJECTED_VALUE, BAD_REQUEST -> new BadRequestException(e.getMessage());
            case UNREACHABLE -> new ServiceNowUnavailableException("ServiceNow did not answer. Try again in a moment.");
            case UNAUTHORIZED, FORBIDDEN, SERVER_ERROR ->
                    new ServiceNowUnavailableException("ServiceNow could not do this now (" + e.kind() + "). " + e.getMessage());
        };
    }

    private String requireText(String text, String field) {
        if (text == null || text.isBlank()) {
            throw new BadRequestException(field + " are required");
        }
        return text.trim();
    }

    private String emptyToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private void fetchIncident(Long incidentId) {
        try {
            incidentClient.get(incidentId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Incident", incidentId);
        }
    }

    private void fetchMajorIncident(Long majorIncidentId) {
        try {
            majorIncidentClient.get(majorIncidentId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Major incident", majorIncidentId);
        }
    }

    private ProblemStatus parseStatus(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return ProblemStatus.valueOf(text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown status " + text);
        }
    }
}
