package com.icc.incident.service;

import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import com.icc.incident.dto.IncidentChangedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Who hears about a change (D44): an employee only about their own incidents; a screen that has gone is dropped. */
class IncidentEventBroadcasterTest {

    /** A fake connection that remembers what it was sent. */
    private static class FakeSink implements IncidentEventBroadcaster.Sink {
        final List<IncidentChangedEvent> events = new ArrayList<>();
        int pings;
        boolean alive = true;

        @Override
        public boolean send(IncidentChangedEvent event) {
            if (!alive) {
                return false;
            }
            events.add(event);
            return true;
        }

        @Override
        public boolean ping() {
            if (!alive) {
                return false;
            }
            pings++;
            return true;
        }
    }

    private final JwtClaims engineer = new JwtClaims(3L, "sai@icc.com", Role.SUPPORT_ENGINEER, 2L, "sn-sai");
    private final JwtClaims admin = new JwtClaims(1L, "mohit@icc.com", Role.ADMIN, null, "sn-mohit");
    private final JwtClaims ananya = new JwtClaims(6L, "ananya@icc.com", Role.EMPLOYEE, null, "sn-ananya");
    private final JwtClaims rohan = new JwtClaims(7L, "rohan@icc.com", Role.EMPLOYEE, null, "sn-rohan");

    private IncidentEventBroadcaster broadcaster;
    private final IncidentChangedEvent event = new IncidentChangedEvent(5L, "INC0010011", "RESOLVED", LocalDateTime.now());

    @BeforeEach
    void setUp() {
        broadcaster = new IncidentEventBroadcaster();
    }

    @Test
    void engineersAndAdmins_hearAboutEveryIncident() {
        FakeSink sai = new FakeSink();
        FakeSink mohit = new FakeSink();
        broadcaster.subscribe(sai, engineer);
        broadcaster.subscribe(mohit, admin);

        broadcaster.publish(event, "sn-ananya");

        assertEquals(1, sai.events.size());
        assertEquals(1, mohit.events.size());
    }

    @Test
    void anEmployee_hearsOnlyAboutTheirOwnIncidents() {
        FakeSink forAnanya = new FakeSink();
        FakeSink forRohan = new FakeSink();
        broadcaster.subscribe(forAnanya, ananya);
        broadcaster.subscribe(forRohan, rohan);

        broadcaster.publish(event, "sn-ananya");

        assertEquals(1, forAnanya.events.size());
        assertEquals(0, forRohan.events.size(), "Rohan did not report it");
    }

    @Test
    void anEmployeeWhoseLoginIsNotLinkedToServiceNow_hearsNothing() {
        FakeSink unlinked = new FakeSink();
        broadcaster.subscribe(unlinked, new JwtClaims(6L, "ananya@icc.com", Role.EMPLOYEE, null));

        broadcaster.publish(event, null);
        broadcaster.publish(event, "sn-ananya");

        assertEquals(0, unlinked.events.size());
    }

    @Test
    void aScreenThatHasGone_isDroppedTheFirstTimeSendingFails() {
        FakeSink gone = new FakeSink();
        broadcaster.subscribe(gone, engineer);
        gone.alive = false;

        broadcaster.publish(event, "sn-ananya");

        assertEquals(0, broadcaster.subscriberCount());
    }

    @Test
    void stopping_removesTheScreen() {
        FakeSink sai = new FakeSink();
        Runnable stop = broadcaster.subscribe(sai, engineer);

        stop.run();
        broadcaster.publish(event, "sn-ananya");

        assertEquals(0, sai.events.size());
        assertEquals(0, broadcaster.subscriberCount());
    }

    @Test
    void theHeartbeat_pingsEveryScreen_andDropsTheOnesThatHaveGone() {
        FakeSink alive = new FakeSink();
        FakeSink gone = new FakeSink();
        broadcaster.subscribe(alive, engineer);
        broadcaster.subscribe(gone, admin);
        gone.alive = false;

        broadcaster.heartbeat();

        assertEquals(1, alive.pings);
        assertEquals(1, broadcaster.subscriberCount());
    }
}
