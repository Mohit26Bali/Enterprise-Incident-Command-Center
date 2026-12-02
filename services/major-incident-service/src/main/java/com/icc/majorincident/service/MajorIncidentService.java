package com.icc.majorincident.service;

import com.icc.common.audit.AuditService;
import com.icc.common.cache.RememberedValue;
import com.icc.common.error.ApiException;
import com.icc.common.error.BadRequestException;
import com.icc.common.error.ConflictException;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.page.PageResponse;
import com.icc.majorincident.client.IncidentClient;
import com.icc.majorincident.client.IncidentClient.IncidentDto;
import com.icc.majorincident.client.IncidentClient.LinkRequest;
import com.icc.majorincident.client.IncidentClient.MoveRequest;
import com.icc.majorincident.dto.DeclareMajorIncidentRequest;
import com.icc.majorincident.dto.InternalMajorIncidentResponse;
import com.icc.majorincident.dto.MajorIncidentDetailResponse;
import com.icc.majorincident.dto.MajorIncidentResponse;
import com.icc.majorincident.dto.MajorIncidentStatsResponse;
import com.icc.majorincident.dto.TimelineEntryResponse;
import com.icc.majorincident.entity.MajorIncidentRef;
import com.icc.majorincident.entity.MajorIncidentStatus;
import com.icc.majorincident.entity.TimelineEntryType;
import com.icc.majorincident.exception.ServiceNowUnavailableException;
import com.icc.majorincident.itsm.MajorIncidentRecord;
import com.icc.majorincident.itsm.MajorIncidentStore;
import com.icc.majorincident.itsm.MajorIncidentStore.Declaration;
import com.icc.majorincident.itsm.MajorIncidentStore.Filter;
import com.icc.majorincident.itsm.MajorIncidentStore.PageResult;
import com.icc.majorincident.itsm.MajorIncidentStore.TimelineRecord;
import com.icc.servicenow.ServiceNowException;
import feign.FeignException;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Major incident management when the major incidents live in ServiceNow (D48, the teacher's rules 2, 3 and 5). Only active when
 * (D48).
 * <ul>
 *   <li>A major incident IS an incident of ServiceNow whose major_incident_state is accepted. Declaring goes through ServiceNow's Scripted REST
 *       API; the status is the incident's own state, so moving the status moves the incident (through the Incident service).</li>
 *   <li>The summary, the timeline and the noted commander are marked work notes of the incident: ICC keeps no copy.</li>
 *   <li>Spring keeps the rules that ServiceNow has no place for (only a priority 1 incident, one major incident per incident, only the next
 *       status) and ICC's numeric key of each major incident, plus the audit trail.</li>
 * </ul>
 */
@Service
public class MajorIncidentService {

    private static final int CRITICAL = 1;
    private static final Pattern MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"([^\"]*)\"");

    /** A major incident as it is now in ServiceNow, with ICC's key for it. */
    private record Held(MajorIncidentRef ref, MajorIncidentRecord record) {
    }

    private final MajorIncidentStore store;
    private final MajorIncidentRefService refs;
    private final MajorPeople people;
    private final IncidentClient incidentClient;
    private final AuditService auditService;
    private final Map<String, Long> incidentIdBySysId = new ConcurrentHashMap<>();

    /** The counts of ServiceNow for the dashboard, which gives up on a slow answer: the last one is returned while a new one is fetched. */
    private final RememberedValue<Map<MajorIncidentStatus, Long>> counts;

    public MajorIncidentService(MajorIncidentStore store, MajorIncidentRefService refs, MajorPeople people,
                                          IncidentClient incidentClient, AuditService auditService) {
        this.store = store;
        this.refs = refs;
        this.people = people;
        this.incidentClient = incidentClient;
        this.auditService = auditService;
        this.counts = new RememberedValue<>("major-incident-counts", () -> servicenow(store::countByStatus), Duration.ofSeconds(15), Duration.ofMinutes(5));
    }

    /** Asks ServiceNow for the counts when the service has started, so that the first dashboard does not wait for it. */
    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        counts.refreshInBackground();
    }

    // ------------------------------------------------------------ declare, list, get

    /** Only a priority 1 incident that is still open, and only once. The incident is declared in ServiceNow, then ICC links to it. */
    public MajorIncidentResponse declare(DeclareMajorIncidentRequest request, JwtClaims caller) {
        IncidentDto incident = fetchIncident(request.incidentId());
        if (incident.priority() != CRITICAL) {
            throw new ConflictException("Only a priority 1 incident can be escalated. " + incident.number() + " has priority " + incident.priority());
        }
        if (incident.sysId() == null) {
            throw new ConflictException("A major incident needs its incident to be in ServiceNow");
        }
        if (incident.majorIncidentId() != null || store.find(incident.sysId()).isPresent()) {
            throw new ConflictException("Incident " + incident.number() + " already has a major incident");
        }
        String commanderSn = people.snOf(request.commanderId());
        String author = authorName(caller);

        MajorIncidentRecord record = servicenow(() -> store.declare(incident.sysId(),
                new Declaration(request.summary().trim(), request.impactSummary().trim(), caller.sn(), commanderSn), author));
        MajorIncidentRef ref = refs.forRecord(record);
        incidentIdBySysId.put(record.sysId(), incident.id());
        // The incident keeps ICC's own link (the number of its major incident), as it always did.
        incidentClient.linkMajorIncident(incident.id(), new LinkRequest(ref.getId()));
        servicenow(() -> {
            store.addTimeline(record.sysId(), author, TimelineEntryType.STATUS_CHANGE, "Major incident declared for " + incident.number());
            return null;
        });

        counts.forget();
        auditService.record(caller.userId(), "MAJOR_INCIDENT_DECLARED", "MAJOR_INCIDENT", ref.getId(),
                "Incident " + incident.number() + ", commander " + request.commanderId());
        return respond(new Held(ref, record));
    }
    public PageResponse<MajorIncidentResponse> list(String statusText, int page, int size) {
        PageResult result = servicenow(() -> store.list(new Filter(parseStatus(statusText)), page, size));
        Map<String, MajorIncidentRef> keys = refs.forRecords(result.rows());
        Map<String, Long> incidentIds = incidentIdsOf(result.rows());

        List<String> sns = new ArrayList<>();
        result.rows().forEach(r -> {
            sns.add(r.commanderSn());
            sns.add(r.declaredBySn());
        });
        Map<String, Long> ids = people.idsOf(sns);

        List<MajorIncidentResponse> items = result.rows().stream()
                .map(r -> toResponse(r, keys.get(r.sysId()), incidentIds.get(r.sysId()), ids))
                .toList();
        return new PageResponse<>(items, result.total(), page, size);
    }
    public MajorIncidentDetailResponse get(Long id) {
        Held held = current(id);
        return new MajorIncidentDetailResponse(respond(held), timelineOf(held.record()));
    }

    // ------------------------------------------------------------ the war room
    public TimelineEntryResponse addTimelineEntry(Long id, String text, JwtClaims caller) {
        Held held = current(id);
        if (held.record().status() == MajorIncidentStatus.CLOSED) {
            throw new ConflictException("Major incident " + id + " is CLOSED. No more updates can be added");
        }
        servicenow(() -> {
            store.addTimeline(held.record().sysId(), authorName(caller), TimelineEntryType.UPDATE, text.trim());
            return null;
        });
        List<TimelineEntryResponse> timeline = timelineOf(held.record());
        return timeline.get(timeline.size() - 1);
    }

    /**
     * Only the next status in the order is allowed. The status is the state of the incident, so the incident is moved (through the Incident
     * service): DECLARED to MITIGATING starts it with the commander, RESOLVED resolves it with the notes, CLOSED closes it.
     * The change is also written to the timeline.
     */
    public MajorIncidentResponse changeStatus(Long id, MajorIncidentStatus requested, String resolutionNotes, JwtClaims caller) {
        Held held = current(id);
        MajorIncidentStatus current = held.record().status();
        if (requested != current.next()) {
            String expected = current.next() == null ? "none (it is already the last status)" : current.next().name();
            throw new ConflictException("Major incident " + id + " is " + current + ". The only allowed next status is " + expected);
        }
        Long incidentId = incidentIdsOf(List.of(held.record())).get(held.record().sysId());
        MoveRequest move = switch (requested) {
            case MITIGATING -> new MoveRequest("IN_PROGRESS", held.record().commanderSn() != null ? held.record().commanderSn() : caller.sn(), null);
            case RESOLVED -> new MoveRequest("RESOLVED", null, resolutionNotes);
            case CLOSED -> new MoveRequest("CLOSED", null, null);
            case DECLARED -> throw new BadRequestException("A major incident cannot go back to DECLARED");
        };
        // The line is written BEFORE the move: a Closed incident takes no more notes in ServiceNow. If the move is refused, that is written too.
        String author = authorName(caller);
        servicenow(() -> {
            store.addTimeline(held.record().sysId(), author, TimelineEntryType.STATUS_CHANGE, "Status changed from " + current + " to " + requested);
            return null;
        });
        try {
            incidentClient.move(incidentId, move);
        } catch (FeignException e) {
            ApiException refusal = translate(e);
            noteQuietly(held.record().sysId(), author, "The change to " + requested + " was refused: " + refusal.getMessage());
            throw refusal;
        }
        counts.forget();
        auditService.record(caller.userId(), "MAJOR_INCIDENT_STATUS_CHANGED", "MAJOR_INCIDENT", id, current + " to " + requested);
        return respond(current(id));
    }

    // ------------------------------------------------------------ used by the RCA and Dashboard services (/internal)
    public InternalMajorIncidentResponse getInternal(Long id) {
        Held held = current(id);
        Long incidentId = incidentIdsOf(List.of(held.record())).get(held.record().sysId());
        return new InternalMajorIncidentResponse(held.ref().getId(), incidentId, held.record().summary(), held.record().status().name());
    }
    public MajorIncidentStatsResponse stats() {
        Map<MajorIncidentStatus, Long> found = counts.get();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        long total = 0;
        long active = 0;
        for (MajorIncidentStatus status : MajorIncidentStatus.values()) {
            Long count = found.get(status);
            if (count != null) {
                byStatus.put(status.name(), count);
                total += count;
                if (status.isActive()) {
                    active += count;
                }
            }
        }
        return new MajorIncidentStatsResponse(total, active, byStatus);
    }

    // ------------------------------------------------------------ helpers

    /** A note that explains a refusal: if it cannot be written either, the refusal itself is what the caller must see. */
    private void noteQuietly(String sysId, String author, String text) {
        try {
            store.addTimeline(sysId, author, TimelineEntryType.STATUS_CHANGE, text);
        } catch (RuntimeException ignored) {
            // nothing more can be done
        }
    }

    /** The major incident with this ICC id, as it is in ServiceNow now. One that is no longer accepted there is a 404 here too. */
    private Held current(Long id) {
        MajorIncidentRef ref = refs.byId(id);
        MajorIncidentRecord record = servicenow(() -> store.find(ref.getSysId()))
                .orElseThrow(() -> new NotFoundException("Major incident", id));
        return new Held(ref, record);
    }

    private MajorIncidentResponse respond(Held held) {
        Map<String, Long> incidentIds = incidentIdsOf(List.of(held.record()));
        List<String> sns = new ArrayList<>();
        sns.add(held.record().commanderSn());
        sns.add(held.record().declaredBySn());
        return toResponse(held.record(), held.ref(), incidentIds.get(held.record().sysId()), people.idsOf(sns));
    }

    private MajorIncidentResponse toResponse(MajorIncidentRecord r, MajorIncidentRef ref, Long incidentId, Map<String, Long> ids) {
        Long declaredBy = lookup(ids, r.declaredBySn());
        return new MajorIncidentResponse(ref.getId(), incidentId == null ? 0L : incidentId, r.summary(), r.impactSummary(),
                lookup(ids, r.commanderSn()), r.status(), declaredBy == null ? 0L : declaredBy, r.declaredAt(), r.resolvedAt(), r.closedAt(), null);
    }

    /** A person that ServiceNow does not name (no commander yet) has no id. */
    private static Long lookup(Map<String, Long> ids, String serviceNowId) {
        return serviceNowId == null ? null : ids.get(serviceNowId);
    }

    /** The timeline has no ids of its own in ServiceNow: a line is numbered by its place (oldest first). */
    private List<TimelineEntryResponse> timelineOf(MajorIncidentRecord record) {
        List<TimelineRecord> lines = servicenow(() -> store.timeline(record.sysId()));
        List<TimelineEntryResponse> answer = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            TimelineRecord line = lines.get(i);
            Long authorId = people.idByName(line.author());
            answer.add(new TimelineEntryResponse((long) i + 1, line.type(), line.text(), authorId == null ? 0L : authorId, line.time()));
        }
        return answer;
    }

    /** ICC's ids of the incidents of these major incidents (one call for those not known yet). */
    private Map<String, Long> incidentIdsOf(List<MajorIncidentRecord> records) {
        List<String> missing = records.stream().filter(r -> !incidentIdBySysId.containsKey(r.sysId())).map(r -> r.sysId() + ":" + r.number()).distinct().toList();
        if (!missing.isEmpty()) {
            try {
                incidentClient.ids(missing).forEach(key -> incidentIdBySysId.put(key.sysId(), key.id()));
            } catch (FeignException e) {
                throw translate(e);
            }
        }
        return incidentIdBySysId;
    }

    private String authorName(JwtClaims caller) {
        String name = people.nameOf(caller.userId());
        return name != null ? name : caller.username();
    }

    private IncidentDto fetchIncident(Long incidentId) {
        try {
            return incidentClient.get(incidentId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Incident", incidentId);
        }
    }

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

    /** An answer of the Incident service (its refusal says why) becomes the same kind of error here. */
    private static ApiException translate(FeignException e) {
        Matcher message = MESSAGE.matcher(e.contentUTF8() == null ? "" : e.contentUTF8());
        String text = message.find() ? message.group(1) : "The Incident service answered " + e.status();
        return switch (e.status()) {
            case 400 -> new BadRequestException(text);
            case 404 -> new NotFoundException(text);
            case 409 -> new ConflictException(text);
            default -> new ServiceNowUnavailableException(text);
        };
    }

    private MajorIncidentStatus parseStatus(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return MajorIncidentStatus.valueOf(text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown status " + text);
        }
    }
}
