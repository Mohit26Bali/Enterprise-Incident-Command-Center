package com.icc.incident.service;

import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import com.icc.incident.dto.IncidentChangedEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Sends "this incident changed" to every open screen (D44). A screen connects once (GET /api/incidents/stream) and stays connected.
 * An employee receives only the events of the incidents they reported; everyone else receives all of them.
 * A screen that has gone away is dropped the first time sending to it fails.
 */
@Service
public class IncidentEventBroadcaster {

    /** Where an event goes. The endpoint wraps a server-sent-events connection in it; the tests use a fake. */
    public interface Sink {
        /** false when the connection is gone. */
        boolean send(IncidentChangedEvent event);

        /** A sign of life, so that proxies keep the connection open. false when the connection is gone. */
        boolean ping();
    }

    private record Subscriber(Sink sink, Role role, String serviceNowId) {
    }

    private final List<Subscriber> subscribers = new CopyOnWriteArrayList<>();

    /** Starts sending to this screen. The returned action stops it. */
    public Runnable subscribe(Sink sink, JwtClaims caller) {
        Subscriber subscriber = new Subscriber(sink, caller.role(), caller.sn());
        subscribers.add(subscriber);
        return () -> subscribers.remove(subscriber);
    }

    /** Tells the screens that may know about this incident. callerSn is the ServiceNow id of the person who reported it. */
    public void publish(IncidentChangedEvent event, String callerSn) {
        for (Subscriber subscriber : subscribers) {
            if (subscriber.role() == Role.EMPLOYEE && (subscriber.serviceNowId() == null || !subscriber.serviceNowId().equals(callerSn))) {
                continue;   // an employee hears only about their own incidents
            }
            if (!subscriber.sink().send(event)) {
                subscribers.remove(subscriber);
            }
        }
    }

    @Scheduled(fixedRate = 15_000)
    public void heartbeat() {
        for (Subscriber subscriber : subscribers) {
            if (!subscriber.sink().ping()) {
                subscribers.remove(subscriber);
            }
        }
    }

    int subscriberCount() {
        return subscribers.size();
    }
}
