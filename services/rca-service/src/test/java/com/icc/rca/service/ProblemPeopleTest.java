package com.icc.rca.service;

import com.icc.common.error.BadRequestException;
import com.icc.rca.client.AssignmentClient;
import com.icc.rca.client.AssignmentClient.InternalUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The two ids of a person: ServiceNow's sys_id and ICC's number (D44). */
@ExtendWith(MockitoExtension.class)
class ProblemPeopleTest {

    @Mock
    private AssignmentClient assignment;

    private ProblemPeople people;

    @BeforeEach
    void setUp() {
        people = new ProblemPeople(assignment);
    }

    private static InternalUser sai() {
        return new InternalUser(3L, "sn-sai", "Sai Vivek", "sai@icc.com", "SUPPORT_ENGINEER", 2L);
    }

    @Test
    void idsOf_asksOnlyForThePeopleItDoesNotKnowYet() {
        when(assignment.usersBySn(List.of("sn-sai"))).thenReturn(List.of(sai()));

        assertEquals(Map.of("sn-sai", 3L), people.idsOf(List.of("sn-sai")));
        assertEquals(Map.of("sn-sai", 3L), people.idsOf(List.of("sn-sai")));
        verify(assignment, times(1)).usersBySn(List.of("sn-sai"));
    }

    @Test
    void idsOf_leavesOutAPersonICCDoesNotKnow_andIgnoresNulls() {
        when(assignment.usersBySn(List.of("sn-ghost"))).thenReturn(List.of());

        assertEquals(Map.of(), people.idsOf(Arrays.asList("sn-ghost", null)));
        assertNull(people.idOf(null));
    }

    @Test
    void snOf_findsTheServiceNowIdOfAnICCUser_andRemembersIt() {
        when(assignment.usersById(List.of(3L))).thenReturn(List.of(sai()));

        assertEquals("sn-sai", people.snOf(3L));
        assertEquals("sn-sai", people.snOf(3L));
        assertEquals(3L, people.idOf("sn-sai"));
        verify(assignment, times(1)).usersById(List.of(3L));
    }

    @Test
    void snOf_ofAUserWhoNeverLoggedInThroughServiceNow_isABadRequest() {
        when(assignment.usersById(List.of(9L))).thenReturn(List.of(new InternalUser(9L, null, "Old Local", "o@icc.com", "EMPLOYEE", null)));

        assertThrows(BadRequestException.class, () -> people.snOf(9L));
        assertNull(people.snOf(null));
    }
}
