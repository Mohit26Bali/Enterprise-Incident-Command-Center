package com.icc.incident.service;

import com.icc.incident.client.AssignmentClient;
import com.icc.incident.client.AssignmentClient.InternalUser;
import com.icc.incident.client.AssignmentClient.TeamDto;
import com.icc.incident.client.AssignmentClient.UserSummary;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is who, for an incident that lives in ServiceNow (D44). ServiceNow knows its people by sys_id and its teams as groups;
 * the screens and the other services use ICC's numeric ids. This service asks the Assignment service and remembers the answers.
 * A person or team that is not found is asked for again only after a short while, so a new one is picked up without a restart.
 */
@Service
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class PeopleDirectory {

    private static final long RETRY_AFTER_MS = 30_000;

    private final AssignmentClient assignment;
    private final Map<String, Long> userIdsBySn = new ConcurrentHashMap<>();
    private final Map<String, Long> unknownSince = new ConcurrentHashMap<>();
    private volatile Map<Long, String> userNames = Map.of();
    private volatile Map<Long, String> teamNames = Map.of();
    private volatile long usersLoadedAt;
    private volatile long teamsLoadedAt;

    public PeopleDirectory(AssignmentClient assignment) {
        this.assignment = assignment;
    }

    /** ICC's numeric id for each of these ServiceNow people. A person ICC does not know is not in the answer. */
    public Map<String, Long> userIds(Collection<String> serviceNowIds) {
        List<String> missing = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (String sn : serviceNowIds) {
            if (sn == null || userIdsBySn.containsKey(sn)) {
                continue;
            }
            Long asked = unknownSince.get(sn);
            if (asked == null || now - asked > RETRY_AFTER_MS) {
                missing.add(sn);
            }
        }
        if (!missing.isEmpty()) {
            for (InternalUser user : assignment.usersBySn(missing.stream().distinct().toList())) {
                if (user.sn() != null) {
                    userIdsBySn.put(user.sn(), user.id());
                }
            }
            missing.stream().filter(sn -> !userIdsBySn.containsKey(sn)).forEach(sn -> unknownSince.put(sn, now));
        }
        Map<String, Long> answer = new HashMap<>();
        for (String sn : serviceNowIds) {
            if (sn != null && userIdsBySn.containsKey(sn)) {
                answer.put(sn, userIdsBySn.get(sn));
            }
        }
        return answer;
    }

    /** The full name of an ICC user, or null. */
    public String nameOf(Long userId) {
        if (userId == null) {
            return null;
        }
        String name = userNames.get(userId);
        if (name == null && reloadUsers()) {
            name = userNames.get(userId);
        }
        return name;
    }

    /** The id of the ICC user with this full name (the author of a comment is written by name), or null. */
    public Long userIdByName(String fullName) {
        if (fullName == null) {
            return null;
        }
        Long id = findUser(fullName);
        if (id == null && reloadUsers()) {
            id = findUser(fullName);
        }
        return id;
    }

    /** ICC's id of the team with this name, or null. */
    public Long teamId(String teamName) {
        if (teamName == null) {
            return null;
        }
        Long id = findTeam(teamName);
        if (id == null && reloadTeams()) {
            id = findTeam(teamName);
        }
        return id;
    }

    /** The name of the team with this id, or null. */
    public String teamName(Long teamId) {
        if (teamId == null) {
            return null;
        }
        String name = teamNames.get(teamId);
        if (name == null && reloadTeams()) {
            name = teamNames.get(teamId);
        }
        return name;
    }

    private Long findUser(String fullName) {
        return userNames.entrySet().stream().filter(e -> Objects.equals(e.getValue(), fullName)).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    private Long findTeam(String name) {
        return teamNames.entrySet().stream().filter(e -> Objects.equals(e.getValue(), name)).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    private synchronized boolean reloadUsers() {
        long now = System.currentTimeMillis();
        if (now - usersLoadedAt < RETRY_AFTER_MS) {
            return false;
        }
        Map<Long, String> names = new HashMap<>();
        for (UserSummary user : assignment.users()) {
            names.put(user.id(), user.fullName());
        }
        userNames = names;
        usersLoadedAt = now;
        return true;
    }

    private synchronized boolean reloadTeams() {
        long now = System.currentTimeMillis();
        if (now - teamsLoadedAt < RETRY_AFTER_MS) {
            return false;
        }
        Map<Long, String> names = new HashMap<>();
        for (TeamDto team : assignment.teams()) {
            names.put(team.id(), team.name());
        }
        teamNames = names;
        teamsLoadedAt = now;
        return true;
    }
}
