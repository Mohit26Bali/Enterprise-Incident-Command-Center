package com.icc.incident.service;

import com.icc.incident.dto.IncidentChangedEvent;
import com.icc.incident.entity.IncidentRef;
import com.icc.incident.itsm.IncidentStore;
import com.icc.incident.itsm.IncidentStore.ChangedIncident;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Watches ServiceNow for changes made by anyone, also in the portal (D44, teacher's rule 2: React in sync with ServiceNow).
 * Every few seconds it asks for the ICC incidents updated in the last minutes. An incident that is new to it, or whose update time
 * is later than the one it announced, is announced to the open screens. The first look only learns what is there and announces nothing,
 * so a restart does not shout about old changes. ServiceNow cannot call a program on a laptop, so asking is the way; a tunnel and a
 * ServiceNow outbound message could make it instant later.
 */
@Service
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class IncidentChangeFeed {

    private static final Logger log = LoggerFactory.getLogger(IncidentChangeFeed.class);
    /** Longer than the pause between two looks, so a slow look never leaves a gap. */
    static final int WINDOW_MINUTES = 3;

    private final IncidentStore store;
    private final IncidentRefService refs;
    private final IncidentEventBroadcaster broadcaster;
    private final Map<String, LocalDateTime> announced = new HashMap<>();
    private boolean learned;

    public IncidentChangeFeed(IncidentStore store, IncidentRefService refs, IncidentEventBroadcaster broadcaster) {
        this.store = store;
        this.refs = refs;
        this.broadcaster = broadcaster;
    }

    @Scheduled(fixedDelayString = "${icc.incident.feed.interval-ms:5000}", initialDelayString = "${icc.incident.feed.initial-delay-ms:15000}")
    public synchronized void poll() {
        List<ChangedIncident> changed;
        try {
            changed = store.changedRecently(WINDOW_MINUTES);
        } catch (RuntimeException e) {
            // ServiceNow asleep or slow: the next look tries again, nothing else depends on this.
            log.debug("The look for changes in ServiceNow failed: {}", e.getMessage());
            return;
        }
        if (!learned) {
            changed.forEach(c -> announced.put(c.sysId(), c.updatedAt()));
            learned = true;
            return;
        }
        for (ChangedIncident incident : changed) {
            LocalDateTime before = announced.get(incident.sysId());
            if (before != null && !incident.updatedAt().isAfter(before)) {
                continue;
            }
            announced.put(incident.sysId(), incident.updatedAt());
            IncidentRef ref = refs.forKey(incident.sysId(), incident.number());
            broadcaster.publish(new IncidentChangedEvent(ref.getId(), incident.number(), incident.state().name(), incident.updatedAt()), incident.callerSn());
        }
        forgetOld(changed);
    }

    /** What has left the window is forgotten, so the memory does not grow. */
    private void forgetOld(List<ChangedIncident> inWindow) {
        announced.keySet().removeIf(sysId -> inWindow.stream().noneMatch(c -> c.sysId().equals(sysId)));
    }
}
