package com.icc.assignment.service;

import com.icc.assignment.dto.UserResponse;
import com.icc.assignment.dto.UserSummaryResponse;
import com.icc.assignment.entity.AppUser;
import com.icc.assignment.mapper.UserMapper;
import com.icc.assignment.repository.AppUserRepository;
import com.icc.common.error.NotFoundException;
import com.icc.common.jwt.JwtClaims;
import com.icc.common.jwt.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private AppUserRepository userRepository;

    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepository, new UserMapper());
    }

    @Test
    void usersBySn_returnsTheKnownPeople_withTheirNumericIds() {
        AppUser sai = new AppUser("sai@icc.com", "Sai Vivek", "sai@icc.com", Role.SUPPORT_ENGINEER, 2L, "abc123");
        org.springframework.test.util.ReflectionTestUtils.setField(sai, "id", 3L);
        when(userRepository.findByExternalIdIn(List.of("abc123", "unknown"))).thenReturn(List.of(sai));

        List<com.icc.assignment.dto.InternalUserResponse> people = service.usersBySn(List.of("abc123", "unknown"));

        assertEquals(1, people.size());
        assertEquals(3L, people.get(0).id());
        assertEquals("abc123", people.get(0).sn());
        assertEquals("Sai Vivek", people.get(0).fullName());
    }

    @Test
    void usersBySn_withNoIds_asksNothing() {
        assertEquals(List.of(), service.usersBySn(List.of()));
        assertEquals(List.of(), service.usersBySn(null));
        org.mockito.Mockito.verify(userRepository, org.mockito.Mockito.never()).findByExternalIdIn(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void usersById_returnsThePeopleWithTheirServiceNowIds() {
        AppUser sai = new AppUser("sai@icc.com", "Sai Vivek", "sai@icc.com", Role.SUPPORT_ENGINEER, 2L, "abc123");
        org.springframework.test.util.ReflectionTestUtils.setField(sai, "id", 3L);
        when(userRepository.findAllById(List.of(3L, 99L))).thenReturn(List.of(sai));

        List<com.icc.assignment.dto.InternalUserResponse> people = service.usersById(List.of(3L, 99L));

        assertEquals(1, people.size());
        assertEquals("abc123", people.get(0).sn());
    }

    @Test
    void usersById_withNoIds_asksNothing() {
        assertEquals(List.of(), service.usersById(List.of()));
        assertEquals(List.of(), service.usersById(null));
        org.mockito.Mockito.verify(userRepository, org.mockito.Mockito.never()).findAllById(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void getMe_returnsTheCallersOwnRecord() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(
                new AppUser(2L, "sd.engineer", "hash", "Sam", "sam@icc.local", Role.SUPPORT_ENGINEER, 1L, true)));

        UserResponse me = service.getMe(new JwtClaims(2L, "sd.engineer", Role.SUPPORT_ENGINEER, 1L));

        assertEquals("sam@icc.local", me.email());
        assertEquals(1L, me.teamId());
    }

    @Test
    void getMe_whenTheUserNoLongerExists_isNotFound() {
        when(userRepository.findById(8L)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class,
                () -> service.getMe(new JwtClaims(8L, "ghost", Role.EMPLOYEE, null)));
    }

    @Test
    void listUsers_returnsOnlyTheBasicFields() {
        when(userRepository.findAll(Sort.by("id"))).thenReturn(List.of(
                new AppUser(1L, "admin", "hash", "Alex", "a@icc.local", Role.ADMIN, null, true)));

        List<UserSummaryResponse> users = service.listUsers();

        assertEquals(1, users.size());
        assertEquals("Alex", users.get(0).fullName());
        assertEquals(Role.ADMIN, users.get(0).role());
    }
}
