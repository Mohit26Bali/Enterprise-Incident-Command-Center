package com.icc.incident.service;

import com.icc.common.audit.AuditService;
import com.icc.common.error.ApiException;
import com.icc.common.error.BadRequestException;
import com.icc.common.error.ConflictException;
import com.icc.common.error.ForbiddenException;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import com.icc.common.page.PageResponse;
import com.icc.incident.client.AssignmentClient;
import com.icc.incident.dto.AddCommentRequest;
import com.icc.incident.dto.CommentResponse;
import com.icc.incident.dto.CreateIncidentRequest;
import com.icc.incident.dto.HoldRequest;
import com.icc.incident.dto.IncidentDetailResponse;
import com.icc.incident.dto.IncidentResponse;
import com.icc.incident.dto.InternalIncidentResponse;
import com.icc.incident.dto.MajorIncidentMoveRequest;
import com.icc.incident.dto.ProblemClosedRequest;
import com.icc.incident.dto.ReopenRequest;
import com.icc.incident.dto.ResolveRequest;
import com.icc.incident.dto.UpdateIncidentRequest;
import com.icc.incident.entity.CommentType;
import com.icc.incident.entity.HoldReason;
import com.icc.incident.entity.IncidentRef;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.exception.ServiceNowUnavailableException;
import com.icc.incident.itsm.IncidentRecord;
import com.icc.incident.itsm.IncidentStore;
import com.icc.incident.itsm.IncidentStore.CommentRecord;
import com.icc.incident.itsm.IncidentStore.Filter;
import com.icc.incident.itsm.IncidentStore.IncidentEdit;
import com.icc.incident.itsm.IncidentStore.NewIncident;
import com.icc.incident.itsm.IncidentStore.PageResult;
import com.icc.incident.itsm.IncidentStore.Transition;
import com.icc.incident.repository.IncidentScope;
import com.icc.servicenow.ServiceNowException;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import com.icc.incident.dto.IncidentChangedEvent;

/**
 * The incident logic when the incident lives in ServiceNow (D44). Active when icc.incident.store=servicenow.
 * <ul>
 *   <li>Rule 2 and 5: nothing about an incident is stored here. Every answer is read from ServiceNow, and every change is written to it.</li>
 *   <li>Rule 4 (stays here): who may do an action (the reporter, an engineer of the owning team, the engineer who accepted it),
 *       routing a report to a team, the fixed lists, the messages.</li>
 *   <li>Rule 3: which state may follow which is ServiceNow's business rules. The checks that are repeated here give the same
 *       friendly message as before and stop a wrong move (for example an accept of an incident somebody else has already accepted)
 *       before it is sent; a refusal that comes from ServiceNow is passed on as a conflict with its own reason.</li>
 * </ul>
 * The incident's numeric id is the key kept in incident_ref (IncidentRefService); the people and teams are found by PeopleDirectory.
 */
@Service
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class ServiceNowIncidentService implements IncidentApi {

    private static final Logger log = LoggerFactory.getLogger(ServiceNowIncidentService.class);

    private final IncidentStore store;
    private final IncidentRefService refs;
    private final PeopleDirectory people;
    private final AssignmentClient assignmentClient;
    private final AuditService auditService;
    private final IncidentEventBroadcaster events;

    public ServiceNowIncidentService(IncidentStore store, IncidentRefService refs, PeopleDirectory people,
                                     AssignmentClient assignmentClient, AuditService auditService, IncidentEventBroadcaster events) {
        this.store = store;
        this.refs = refs;
        this.people = people;
        this.assignmentClient = assignmentClient;
        this.auditService = auditService;
        this.events = events;
    }

    // ------------------------------------------------------------------ report, list, read

    @Override
    public IncidentResponse create(CreateIncidentRequest request, JwtClaims caller) {
        String category = IncidentCategories.require(request.category());
        String subcategory = IncidentCategories.requireSubcategory(category, request.subcategory());
        String callerSn = requireSn(caller);
        Long teamId = resolveTeam(category);
        String teamName = people.teamName(teamId);
        if (teamName == null) {
            throw new BadRequestException("Team " + teamId + " is not known");
        }

        IncidentRecord created = servicenow(() -> store.create(new NewIncident(request.shortDescription().trim(),
                request.description().trim(), category, subcategory, request.impact(), request.urgency(), callerSn, teamName)));
        IncidentRef ref = refs.forRecord(created);

        auditService.record(caller.userId(), "INCIDENT_CREATED", "INCIDENT", ref.getId(),
                "Priority " + created.priority() + ", category " + category + ", team " + teamId);
        announce(created, ref);
        return toResponse(created, ref);
    }

    @Override
    public PageResponse<IncidentResponse> list(String scopeText, String stateText, String text, int page, int size, JwtClaims caller) {
        IncidentScope scope = IncidentScope.parse(scopeText);
        if (caller.role() == Role.EMPLOYEE && scope != IncidentScope.MINE) {
            throw new ForbiddenException("Employees can only list their own incidents");
        }
        IncidentState state = parseState(stateText);
        String callerSn = scope == IncidentScope.ALL ? caller.sn() : requireSn(caller);
        String teamName = scope == IncidentScope.ASSIGNED && caller.teamId() != null ? people.teamName(caller.teamId()) : null;

        Filter filter = new Filter(scope, callerSn, callerSn, teamName, state, text);
        PageResult result = servicenow(() -> store.list(filter, page, size));

        Map<String, IncidentRef> keys = refs.forRecords(result.rows());
        Map<String, Long> userIds = userIdsOf(result.rows());
        List<IncidentResponse> items = result.rows().stream().map(r -> toResponse(r, keys.get(r.sysId()), userIds)).toList();
        return new PageResponse<>(items, result.total(), page, size);
    }

    @Override
    public IncidentDetailResponse get(Long id, JwtClaims caller) {
        Held held = visible(id, caller);
        List<CommentRecord> comments = servicenow(() -> store.comments(held.record().sysId()));
        List<CommentResponse> shown = new ArrayList<>();
        for (CommentRecord comment : comments) {
            if (caller.role() == Role.EMPLOYEE && comment.workNote()) {
                continue;   // an employee never sees work notes
            }
            shown.add(toComment(shown.size() + 1L, id, comment));
        }
        return new IncidentDetailResponse(toResponse(held.record(), held.ref()), shown);
    }

    // ------------------------------------------------------------------ edit and comment

    @Override
    public IncidentResponse update(Long id, UpdateIncidentRequest request, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        if (!incident.state().isOpen()) {
            throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + " and can no longer be edited");
        }
        String category = null;
        String subcategory = null;
        if (request.category() != null) {
            category = IncidentCategories.require(request.category());
            // A subcategory belongs to one category: when the category changes, an old one that no longer fits is cleared.
            if (incident.subcategory() != null && request.subcategory() == null
                    && !IncidentCategories.SUBCATEGORIES.getOrDefault(category, List.of()).contains(incident.subcategory())) {
                subcategory = "";
            }
        }
        if (request.subcategory() != null) {
            subcategory = IncidentCategories.requireSubcategory(category != null ? category : incident.category(), request.subcategory());
        }
        String description = request.description() == null ? null : request.description().trim();
        IncidentEdit edit = new IncidentEdit(null, description, category, subcategory, request.impact(), request.urgency());

        IncidentRecord updated = servicenow(() -> store.edit(incident.sysId(), edit));
        auditService.record(caller.userId(), "INCIDENT_UPDATED", "INCIDENT", id,
                "Priority is now " + updated.priority() + ", category " + updated.category());
        announce(updated, held.ref());
        return toResponse(updated, held.ref());
    }

    @Override
    public CommentResponse addComment(Long id, AddCommentRequest request, JwtClaims caller) {
        Held held = visible(id, caller);
        IncidentRecord incident = held.record();
        // CLOSED and CANCELLED are final (D39): no comments. A RESOLVED incident still takes them (it can be reopened).
        if (incident.state() == IncidentState.CANCELLED || incident.state() == IncidentState.CLOSED) {
            throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + " and takes no comments");
        }
        if (caller.role() == Role.EMPLOYEE && request.type() == CommentType.WORK_NOTE) {
            throw new ForbiddenException("Employees cannot add work notes");
        }
        String body = request.body().trim();
        servicenow(() -> {
            store.addComment(incident.sysId(), authorName(caller), request.type() == CommentType.WORK_NOTE, body);
            return null;
        });
        List<CommentRecord> all = servicenow(() -> store.comments(incident.sysId()));
        // The comment just written is the newest one of its kind.
        CommentRecord saved = all.stream().filter(c -> c.workNote() == (request.type() == CommentType.WORK_NOTE)).reduce((a, b) -> b)
                .orElse(new CommentRecord(java.time.LocalDateTime.now(), authorName(caller), request.type() == CommentType.WORK_NOTE, body));
        announce(incident, held.ref());
        return new CommentResponse((long) all.size(), id, request.type(), body, caller.userId(), saved.time());
    }

    // ------------------------------------------------------------------ the moves of an incident

    /** NEW to IN_PROGRESS. The engineer must belong to the team the incident is assigned to. */
    @Override
    public IncidentResponse accept(Long id, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        requireState(incident, "accepted", IncidentState.NEW);
        requireTeam(incident, caller);
        IncidentRecord moved = move(incident, Transition.to(IncidentState.IN_PROGRESS).withAssignee(requireSn(caller)));
        auditService.record(caller.userId(), "INCIDENT_ACCEPTED", "INCIDENT", id, null);
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    @Override
    public IncidentResponse hold(Long id, HoldRequest request, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        requireState(incident, "put on hold", IncidentState.IN_PROGRESS);
        requireAssignee(incident, caller, "put the incident on hold");
        String comment = request.comment() == null ? "" : request.comment().trim();
        if (request.reason() == HoldReason.AWAITING_CALLER && comment.isEmpty()) {
            throw new BadRequestException("Tell the caller what is needed (a comment is required when waiting for the caller)");
        }
        Transition hold = Transition.to(IncidentState.ON_HOLD).withHold(request.reason());
        if (!comment.isEmpty()) {
            // Waiting for the caller: the caller must see the comment. Any other reason: an internal work note.
            hold = hold.withComment(authorName(caller), comment, request.reason() != HoldReason.AWAITING_CALLER);
        }
        IncidentRecord moved = move(incident, hold);
        auditService.record(caller.userId(), "INCIDENT_HELD", "INCIDENT", id, "Reason " + request.reason());
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    @Override
    public IncidentResponse resume(Long id, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        requireState(incident, "resumed", IncidentState.ON_HOLD);
        requireAssignee(incident, caller, "resume the incident");
        IncidentRecord moved = move(incident, Transition.to(IncidentState.IN_PROGRESS));
        auditService.record(caller.userId(), "INCIDENT_RESUMED", "INCIDENT", id, null);
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    @Override
    public IncidentResponse cancel(Long id, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        if (!incident.state().isOpen()) {
            throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + ". Only an open incident can be cancelled");
        }
        requireTeam(incident, caller);
        IncidentRecord moved = move(incident, Transition.to(IncidentState.CANCELLED));
        auditService.record(caller.userId(), "INCIDENT_CANCELLED", "INCIDENT", id, null);
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    @Override
    public IncidentResponse resolve(Long id, ResolveRequest request, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        requireState(incident, "resolved", IncidentState.IN_PROGRESS);
        if (!isMe(incident.assignedToSn(), caller)) {
            throw new ForbiddenException("Only the engineer who accepted the incident can resolve it");
        }
        // Checked before anything is sent: it must be one of the fixed values (D36).
        String code = ResolutionCodes.require(request.resolutionCode());
        IncidentRecord moved = move(incident, Transition.to(IncidentState.RESOLVED).withResolution(code, request.resolutionNotes().trim()));
        auditService.record(caller.userId(), "INCIDENT_RESOLVED", "INCIDENT", id, "Resolution code " + code);
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    @Override
    public IncidentResponse close(Long id, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        requireState(incident, "closed", IncidentState.RESOLVED);
        requireTeam(incident, caller);
        IncidentRecord moved = move(incident, Transition.to(IncidentState.CLOSED));
        auditService.record(caller.userId(), "INCIDENT_CLOSED", "INCIDENT", id, null);
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    /**
     * RESOLVED back to work (D34; a CLOSED incident is final, D39). Only the reporter or an engineer of the owning team, and a reason is
     * required. It goes back IN_PROGRESS to the engineer who had it, or NEW when nobody did. The reason is saved as a comment in the
     * same call (ServiceNow's rule refuses a reopen without one).
     */
    @Override
    public IncidentResponse reopen(Long id, ReopenRequest request, JwtClaims caller) {
        Held held = visible(id, caller);
        IncidentRecord incident = held.record();
        if (incident.state() != IncidentState.RESOLVED) {
            throw new ConflictException("Incident " + incident.number() + " is " + incident.state()
                    + ". Only a RESOLVED incident can be reopened"
                    + (incident.state() == IncidentState.CLOSED ? "; a closed incident is final, report a new one" : ""));
        }
        if (caller.role() == Role.SUPPORT_ENGINEER && !sameTeam(incident, caller)) {
            throw new ForbiddenException("This incident belongs to another team");
        }
        boolean nobodyHadIt = incident.assignedToSn() == null;
        Transition reopen = Transition.to(nobodyHadIt ? IncidentState.NEW : IncidentState.IN_PROGRESS)
                .withComment(authorName(caller), "Reopened: " + request.reason().trim(), false);
        if (nobodyHadIt) {
            reopen = reopen.withAssignee("");
        }
        IncidentRecord moved = move(incident, reopen);
        auditService.record(caller.userId(), "INCIDENT_REOPENED", "INCIDENT", id, "From " + incident.state());
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    /** Moves an incident to another team. The new team has to accept it: ServiceNow's rule puts it back to New with nobody assigned. */
    @Override
    public IncidentResponse reassign(Long id, Long teamId, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        if (!incident.state().isOpen()) {
            throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + " and can no longer be reassigned");
        }
        String newTeam = assignmentClient.teams().stream().filter(t -> t.id().equals(teamId)).map(AssignmentClient.TeamDto::name).findFirst()
                .orElseThrow(() -> new BadRequestException("Team " + teamId + " does not exist"));
        Long oldTeamId = people.teamId(incident.teamName());
        IncidentRecord moved = servicenow(() -> store.reassign(incident.sysId(), newTeam));
        auditService.record(caller.userId(), "INCIDENT_REASSIGNED", "INCIDENT", id, "Team " + oldTeamId + " to team " + teamId);
        announce(moved, held.ref());
        return toResponse(moved, held.ref());
    }

    // ------------------------------------------------------------------ used by the Major Incident, RCA and Dashboard services

    @Override
    public InternalIncidentResponse getInternal(Long id) {
        return toInternal(load(id));
    }

    /**
     * Called by the RCA service when a problem that covers this incident is closed (D32). An incident that is ON_HOLD goes back to
     * IN_PROGRESS, and the problem's close notes are added as a work note. A finished incident is left alone.
     * (ServiceNow's own rule does not do this for a normal close: it only acts when a problem is marked as a duplicate, D46.)
     */
    @Override
    public InternalIncidentResponse problemClosed(Long id, ProblemClosedRequest request, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        log.info("Problem {} closed: incident {} is {} in ServiceNow", request.problemNumber(), incident.number(), incident.state());
        if (!incident.state().isOpen()) {
            return toInternal(held);
        }
        boolean woken = incident.state() == IncidentState.ON_HOLD;
        String notes = request.closeNotes() == null ? "" : request.closeNotes().trim();
        String text = "Related problem " + request.problemNumber() + " closed with the following close notes:\n\n" + notes;
        if (woken) {
            Transition resume = Transition.to(IncidentState.IN_PROGRESS);
            move(incident, notes.isEmpty() ? resume : resume.withComment(authorName(caller), text, true));
        } else if (!notes.isEmpty()) {
            servicenow(() -> {
                store.addComment(incident.sysId(), authorName(caller), true, text);
                return null;
            });
        }
        auditService.record(caller.userId(), "PROBLEM_CLOSED_NOTICE", "INCIDENT", id,
                "Problem " + request.problemNumber() + (woken ? ", incident resumed" : ""));
        return toInternal(load(id));
    }

    /**
     * The incident follows the status of its major incident (D48): DECLARED is New, MITIGATING is In Progress (the commander works on it),
     * RESOLVED is Resolved (code "Solution provided", with notes), CLOSED is Closed. ServiceNow's own rules still decide what is allowed.
     */
    @Override
    public InternalIncidentResponse moveForMajorIncident(Long id, MajorIncidentMoveRequest request, JwtClaims caller) {
        Held held = load(id);
        IncidentRecord incident = held.record();
        IncidentState target;
        try {
            target = IncidentState.valueOf(request.target().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown target " + request.target());
        }
        String notes = request.notes() == null ? "" : request.notes().trim();
        Transition transition;
        switch (target) {
            case IN_PROGRESS -> {
                if (incident.state() != IncidentState.NEW && incident.state() != IncidentState.ON_HOLD) {
                    throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + ". It can only start from NEW or ON_HOLD");
                }
                transition = Transition.to(IncidentState.IN_PROGRESS);
                if (incident.state() == IncidentState.NEW) {
                    String assignee = request.assigneeSn() != null && !request.assigneeSn().isBlank() ? request.assigneeSn() : caller.sn();
                    transition = transition.withAssignee(assignee);
                }
            }
            case RESOLVED -> {
                if (incident.state() != IncidentState.IN_PROGRESS && incident.state() != IncidentState.ON_HOLD) {
                    throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + ". It can only be resolved from IN_PROGRESS or ON_HOLD");
                }
                transition = Transition.to(IncidentState.RESOLVED)
                        .withResolution(ResolutionCodes.require("Solution provided"), notes.isEmpty() ? "The major incident was resolved" : notes);
            }
            case CLOSED -> {
                requireState(incident, "closed", IncidentState.RESOLVED);
                transition = Transition.to(IncidentState.CLOSED);
            }
            default -> throw new BadRequestException("A major incident moves its incident to IN_PROGRESS, RESOLVED or CLOSED, not " + target);
        }
        IncidentRecord moved = move(incident, transition);
        auditService.record(caller.userId(), "INCIDENT_MOVED_BY_MAJOR_INCIDENT", "INCIDENT", id, incident.state() + " to " + target);
        announce(moved, held.ref());
        return toInternal(load(id));
    }

    /** One incident belongs to at most one major incident. This link is ICC's own data, so it is kept in incident_ref. */
    @Override
    public void linkMajorIncident(Long id, Long majorIncidentId, JwtClaims caller) {
        IncidentRef ref = refs.byId(id);
        if (ref.getMajorIncidentId() != null && !ref.getMajorIncidentId().equals(majorIncidentId)) {
            throw new ConflictException("Incident " + ref.getNumber() + " already has a major incident");
        }
        refs.link(ref, majorIncidentId);
        auditService.record(caller.userId(), "MAJOR_INCIDENT_LINKED", "INCIDENT", id, "Major incident " + majorIncidentId);
    }

    // ------------------------------------------------------------------ helpers

    private record Held(IncidentRecord record, IncidentRef ref) {
    }

    /** Tells the open screens at once that this incident changed (the live feed would find it a few seconds later). */
    private void announce(IncidentRecord record, IncidentRef ref) {
        events.publish(new IncidentChangedEvent(ref.getId(), record.number(), record.state().name(), java.time.LocalDateTime.now()), record.callerSn());
    }

    private Held load(Long id) {
        IncidentRef ref = refs.byId(id);
        IncidentRecord record = servicenow(() -> store.find(ref.getSysId()))
                .orElseThrow(() -> new NotFoundException("Incident", id));
        return new Held(record, ref);
    }

    /** Employees see only their own incidents; for anyone else's it answers "not found". */
    private Held visible(Long id, JwtClaims caller) {
        Held held = load(id);
        if (caller.role() == Role.EMPLOYEE && !isMe(held.record().callerSn(), caller)) {
            throw new NotFoundException("Incident", id);
        }
        return held;
    }

    private IncidentRecord move(IncidentRecord incident, Transition transition) {
        return servicenow(() -> store.transition(incident.sysId(), transition));
    }

    private static boolean isMe(String serviceNowId, JwtClaims caller) {
        return caller.sn() != null && caller.sn().equals(serviceNowId);
    }

    private static String requireSn(JwtClaims caller) {
        if (caller.sn() == null) {
            throw new ForbiddenException("Your login is not linked to ServiceNow. Log in again (the login is checked in ServiceNow, D43).");
        }
        return caller.sn();
    }

    private boolean sameTeam(IncidentRecord incident, JwtClaims caller) {
        return caller.teamId() != null && Objects.equals(people.teamId(incident.teamName()), caller.teamId());
    }

    private void requireTeam(IncidentRecord incident, JwtClaims caller) {
        if (!sameTeam(incident, caller)) {
            throw new ForbiddenException("This incident belongs to another team");
        }
    }

    private static void requireAssignee(IncidentRecord incident, JwtClaims caller, String action) {
        if (!isMe(incident.assignedToSn(), caller)) {
            throw new ForbiddenException("Only the engineer working on the incident can " + action);
        }
    }

    private static void requireState(IncidentRecord incident, String action, IncidentState required) {
        if (incident.state() != required) {
            throw new ConflictException("Incident " + incident.number() + " is " + incident.state() + ". It can only be " + action + " from " + required);
        }
    }

    /** A comment is written with the name of the person (every ICC comment is saved by the integration user). */
    private String authorName(JwtClaims caller) {
        String name = people.nameOf(caller.userId());
        return name != null ? name : caller.username();
    }

    private Long resolveTeam(String category) {
        try {
            return assignmentClient.resolve(category).teamId();
        } catch (FeignException.NotFound e) {
            throw new BadRequestException("No team handles category " + category);
        }
    }

    private static IncidentState parseState(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return IncidentState.valueOf(text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown state " + text);
        }
    }

    // ---- answers

    private Map<String, Long> userIdsOf(List<IncidentRecord> records) {
        Set<String> ids = new HashSet<>();
        for (IncidentRecord record : records) {
            if (record.callerSn() != null) {
                ids.add(record.callerSn());
            }
            if (record.assignedToSn() != null) {
                ids.add(record.assignedToSn());
            }
        }
        return ids.isEmpty() ? Map.of() : people.userIds(ids);
    }

    private IncidentResponse toResponse(IncidentRecord record, IncidentRef ref) {
        return toResponse(record, ref, userIdsOf(List.of(record)));
    }

    /**
     * The shape the screens know. A person ICC does not know (an incident made in the ServiceNow portal by someone else) and a group
     * that is no team have the id 0; the screens then show no name.
     */
    private IncidentResponse toResponse(IncidentRecord r, IncidentRef ref, Map<String, Long> userIds) {
        Long teamId = people.teamId(r.teamName());
        return new IncidentResponse(ref.getId(), r.number(), r.shortDescription(), r.description(), r.category(), r.subcategory(),
                r.impact(), r.urgency(), r.priority(), r.state(),
                userIds.getOrDefault(r.callerSn(), 0L), teamId == null ? 0L : teamId,
                r.assignedToSn() == null ? null : userIds.get(r.assignedToSn()),
                r.holdReason(), r.resolutionCode(), r.resolutionNotes(), ref.getMajorIncidentId(),
                r.createdAt(), r.updatedAt(), r.resolvedAt(), r.closedAt(), null);
    }

    private CommentResponse toComment(long number, Long incidentId, CommentRecord comment) {
        Long authorId = people.userIdByName(comment.author());
        return new CommentResponse(number, incidentId, comment.workNote() ? CommentType.WORK_NOTE : CommentType.COMMENT,
                comment.body(), authorId == null ? 0L : authorId, comment.time());
    }

    private static InternalIncidentResponse toInternal(Held held) {
        IncidentRecord r = held.record();
        return new InternalIncidentResponse(held.ref().getId(), r.number(), r.shortDescription(), r.priority(), r.state().name(),
                held.ref().getMajorIncidentId(), r.sysId());
    }

    // ---- ServiceNow failures become the usual errors

    private <T> T servicenow(Supplier<T> call) {
        try {
            return call.get();
        } catch (ServiceNowException e) {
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
}
