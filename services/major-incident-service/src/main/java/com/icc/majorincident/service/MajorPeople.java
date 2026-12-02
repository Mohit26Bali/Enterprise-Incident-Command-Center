package com.icc.majorincident.service;

import com.icc.common.error.BadRequestException;
import com.icc.majorincident.client.AssignmentClient;
import com.icc.majorincident.client.AssignmentClient.InternalUser;
import com.icc.majorincident.client.AssignmentClient.UserSummary;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is who, for a major incident that lives in ServiceNow (D48): ServiceNow's sys_id of a person, ICC's numeric id of the same person and
 * the name. Asks the Assignment service and remembers what it learned (a person's ids never change).
 */
@Service
public class MajorPeople {

    private static final long RELOAD_AFTER_MS = 30_000;

    private final AssignmentClient assignment;
    private final Map<String, Long> idBySn = new ConcurrentHashMap<>();
    private final Map<Long, String> snById = new ConcurrentHashMap<>();
    private final Map<Long, String> nameById = new ConcurrentHashMap<>();
    private volatile Map<String, Long> idByName = Map.of();
    private volatile long namesLoadedAt;

    public MajorPeople(AssignmentClient assignment) {
        this.assignment = assignment;
    }

    /** ICC's id for each of these ServiceNow people. A person ICC does not know is not in the answer. */
    public Map<String, Long> idsOf(Collection<String> serviceNowIds) {
        List<String> missing = serviceNowIds.stream().filter(sn -> sn != null && !idBySn.containsKey(sn)).distinct().toList();
        if (!missing.isEmpty()) {
            assignment.usersBySn(missing).forEach(this::remember);
        }
        Map<String, Long> answer = new HashMap<>();
        for (String sn : serviceNowIds) {
            if (sn != null && idBySn.containsKey(sn)) {
                answer.put(sn, idBySn.get(sn));
            }
        }
        return answer;
    }

    public Long idOf(String serviceNowId) {
        return serviceNowId == null ? null : idsOf(List.of(serviceNowId)).get(serviceNowId);
    }

    /** The ServiceNow id of an ICC user, to write it into a record. A user who never logged in through ServiceNow has none: a 400. */
    public String snOf(Long userId) {
        if (userId == null) {
            return null;
        }
        String sn = snById.get(userId);
        if (sn == null) {
            assignment.usersById(List.of(userId)).forEach(this::remember);
            sn = snById.get(userId);
        }
        if (sn == null) {
            throw new BadRequestException("User " + userId + " is not known in ServiceNow. Choose someone who has logged in");
        }
        return sn;
    }

    /** The full name of an ICC user, or null. */
    public String nameOf(Long userId) {
        if (userId == null) {
            return null;
        }
        String name = nameById.get(userId);
        if (name == null) {
            assignment.usersById(List.of(userId)).forEach(this::remember);
            name = nameById.get(userId);
        }
        return name;
    }

    /** The id of the ICC user with this full name (a timeline line is written by name), or null. */
    public Long idByName(String fullName) {
        if (fullName == null) {
            return null;
        }
        Long id = idByName.get(fullName);
        if (id == null && System.currentTimeMillis() - namesLoadedAt > RELOAD_AFTER_MS) {
            Map<String, Long> loaded = new HashMap<>();
            for (UserSummary user : assignment.users()) {
                loaded.put(user.fullName(), user.id());
            }
            idByName = loaded;
            namesLoadedAt = System.currentTimeMillis();
            id = loaded.get(fullName);
        }
        return id;
    }

    private void remember(InternalUser user) {
        nameById.put(user.id(), user.fullName());
        if (user.sn() != null && !user.sn().isBlank()) {
            idBySn.put(user.sn(), user.id());
            snById.put(user.id(), user.sn());
        }
    }
}
