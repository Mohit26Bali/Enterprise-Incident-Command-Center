package com.icc.rca.service;

import com.icc.common.error.BadRequestException;
import com.icc.rca.client.AssignmentClient;
import com.icc.rca.client.AssignmentClient.InternalUser;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is who, for a problem that lives in ServiceNow (D44): ServiceNow's sys_id of a person and ICC's numeric id of the same person.
 * Asks the Assignment service and remembers what it learned (a person's two ids never change).
 */
@Service
public class ProblemPeople {

    private final AssignmentClient assignment;
    private final Map<String, Long> idBySn = new ConcurrentHashMap<>();
    private final Map<Long, String> snById = new ConcurrentHashMap<>();

    public ProblemPeople(AssignmentClient assignment) {
        this.assignment = assignment;
    }

    /** ICC's id for each of these ServiceNow people. A person ICC does not know is not in the answer. */
    public Map<String, Long> idsOf(Collection<String> serviceNowIds) {
        List<String> missing = serviceNowIds.stream().filter(sn -> sn != null && !idBySn.containsKey(sn)).distinct().toList();
        if (!missing.isEmpty()) {
            for (InternalUser user : assignment.usersBySn(missing)) {
                remember(user);
            }
        }
        Map<String, Long> answer = new HashMap<>();
        for (String sn : serviceNowIds) {
            if (sn != null && idBySn.containsKey(sn)) {
                answer.put(sn, idBySn.get(sn));
            }
        }
        return answer;
    }

    /** ICC's id of one ServiceNow person, or null. */
    public Long idOf(String serviceNowId) {
        return serviceNowId == null ? null : idsOf(List.of(serviceNowId)).get(serviceNowId);
    }

    /**
     * The ServiceNow id of an ICC user, to write it into a problem. A user who has never logged in through ServiceNow has none:
     * that is a request the caller must change, so it is a 400.
     */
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

    private void remember(InternalUser user) {
        if (user.sn() != null && !user.sn().isBlank()) {
            idBySn.put(user.sn(), user.id());
            snById.put(user.id(), user.sn());
        }
    }
}
