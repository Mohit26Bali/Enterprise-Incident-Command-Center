package com.icc.incident.controller;

import com.icc.common.jwt.JwtClaims;
import com.icc.incident.dto.IncidentChangedEvent;
import com.icc.incident.service.IncidentEventBroadcaster;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

/**
 * The live feed of changes (D44): a screen connects once and receives "this incident changed" as server-sent events.
 * Any logged-in person may connect; an employee receives only the events of their own incidents (see the broadcaster).
 * The browser's EventSource cannot send a login header, so the screens read the stream with fetch (see frontend/src/api/liveUpdates.ts).
 */
@RestController
@RequestMapping("/api/incidents")
public class IncidentStreamController {

    /**
     * A connection lives this long; the screen connects again by itself. Short on purpose: when a browser leaves, the gateway goes on reading
     * the stream (it drains the answer before closing it) and holds one of its request threads until the stream ends here.
     */
    private static final long CONNECTION_MS = 60 * 1000L;

    private final IncidentEventBroadcaster broadcaster;

    public IncidentStreamController(IncidentEventBroadcaster broadcaster) {
        this.broadcaster = broadcaster;
    }

    // Declared next to /{id}: the literal path wins, so "stream" is never read as an id.
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@AuthenticationPrincipal JwtClaims caller) throws IOException {
        SseEmitter emitter = new SseEmitter(CONNECTION_MS);
        Runnable stop = broadcaster.subscribe(new IncidentEventBroadcaster.Sink() {
            @Override
            public boolean send(IncidentChangedEvent event) {
                try {
                    emitter.send(SseEmitter.event().name("incident").data(event, MediaType.APPLICATION_JSON));
                    return true;
                } catch (IOException | IllegalStateException e) {
                    return false;
                }
            }

            @Override
            public boolean ping() {
                try {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                    return true;
                } catch (IOException | IllegalStateException e) {
                    return false;
                }
            }
        }, caller);
        emitter.onCompletion(stop);
        // the normal end of every stream: completed here, so it is not logged as an error
        emitter.onTimeout(() -> {
            stop.run();
            emitter.complete();
        });
        emitter.onError(error -> stop.run());
        // A first message, so the screen knows the connection works.
        emitter.send(SseEmitter.event().name("ready").data("connected"));
        return emitter;
    }
}
