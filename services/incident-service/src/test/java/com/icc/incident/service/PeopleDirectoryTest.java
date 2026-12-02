package com.icc.incident.service;

import com.icc.incident.client.AssignmentClient;
import com.icc.incident.client.AssignmentClient.InternalUser;
import com.icc.incident.client.AssignmentClient.TeamDto;
import com.icc.incident.client.AssignmentClient.UserSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who is who for an incident in ServiceNow (D44): the answers of the Assignment service are asked for once and remembered. */
class PeopleDirectoryTest {

    private AssignmentClient assignment;
    private PeopleDirectory people;

    @BeforeEach
    void setUp() {
        assignment = mock(AssignmentClient.class);
        people = new PeopleDirectory(assignment);
    }

    @Test
    void aPersonIsAskedForOnce_andThenRemembered() {
        when(assignment.usersBySn(List.of("sn-sai"))).thenReturn(List.of(new InternalUser(3L, "sn-sai", "Sai Vivek", "sai@icc.com", "SUPPORT_ENGINEER", 2L)));

        assertEquals(Map.of("sn-sai", 3L), people.userIds(List.of("sn-sai")));
        assertEquals(Map.of("sn-sai", 3L), people.userIds(List.of("sn-sai")));

        verify(assignment, times(1)).usersBySn(anyList());
    }

    @Test
    void aPageOfPeople_isOneCall_forTheOnesNotKnownYet() {
        when(assignment.usersBySn(List.of("sn-sai"))).thenReturn(List.of(new InternalUser(3L, "sn-sai", "Sai Vivek", "sai@icc.com", "SUPPORT_ENGINEER", 2L)));
        people.userIds(List.of("sn-sai"));
        when(assignment.usersBySn(List.of("sn-ananya"))).thenReturn(List.of(new InternalUser(6L, "sn-ananya", "Ananya Iyer", "ananya@icc.com", "EMPLOYEE", null)));

        Map<String, Long> ids = people.userIds(List.of("sn-sai", "sn-ananya"));

        assertEquals(Map.of("sn-sai", 3L, "sn-ananya", 6L), ids);
        verify(assignment, times(2)).usersBySn(anyList());
    }

    @Test
    void aPersonICCDoesNotKnow_isLeftOut_andNotAskedForAgainStraightAway() {
        when(assignment.usersBySn(List.of("sn-stranger"))).thenReturn(List.of());

        assertEquals(Map.of(), people.userIds(List.of("sn-stranger")));
        assertEquals(Map.of(), people.userIds(List.of("sn-stranger")));

        verify(assignment, times(1)).usersBySn(anyList());
    }

    @Test
    void nullIdsAreIgnored() {
        assertEquals(Map.of(), people.userIds(java.util.Arrays.asList((String) null)));
        verify(assignment, times(0)).usersBySn(anyList());
    }

    @Test
    void teamsAreFoundByNameAndById() {
        when(assignment.teams()).thenReturn(List.of(new TeamDto(2L, "Network", "n"), new TeamDto(3L, "Database", "d")));

        assertEquals(2L, people.teamId("Network"));
        assertEquals("Database", people.teamName(3L));
        assertNull(people.teamId(null));
        assertNull(people.teamName(null));
        verify(assignment, times(1)).teams();
    }

    @Test
    void namesOfPeopleAreFoundByIdAndByName() {
        when(assignment.users()).thenReturn(List.of(new UserSummary(3L, "Sai Vivek", "SUPPORT_ENGINEER", 2L)));

        assertEquals("Sai Vivek", people.nameOf(3L));
        assertEquals(3L, people.userIdByName("Sai Vivek"));
        assertNull(people.userIdByName("Nobody Known"));
    }
}
