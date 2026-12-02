package com.icc.assignment.service;

import com.icc.assignment.dto.LoginRequest;
import com.icc.assignment.dto.LoginResponse;
import com.icc.assignment.entity.AppUser;
import com.icc.assignment.entity.Team;
import com.icc.assignment.exception.IdentityUnavailableException;
import com.icc.assignment.exception.InvalidCredentialsException;
import com.icc.assignment.itsm.IdentityProvider;
import com.icc.assignment.itsm.IdentityProvider.Identity;
import com.icc.assignment.mapper.UserMapper;
import com.icc.assignment.repository.AppUserRepository;
import com.icc.assignment.repository.TeamRepository;
import com.icc.common.audit.AuditService;
import com.icc.common.error.ForbiddenException;
import com.icc.common.jwt.Role;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The login when ServiceNow is the source of users and groups (D43, teacher's rules 6 and 7). */
@ExtendWith(MockitoExtension.class)
class AuthServiceIdentityTest {

    @Mock
    private AppUserRepository userRepository;
    @Mock
    private TeamRepository teamRepository;
    @Mock
    private TokenService tokenService;
    @Mock
    private AuditService auditService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private IdentityProvider identityProvider;

    private AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(userRepository, passwordEncoder, tokenService, new UserMapper(), auditService,
                Optional.of(identityProvider), teamRepository, new GroupRoleResolver("_eicc"));
        lenient().when(teamRepository.findAll()).thenReturn(List.of(new Team(1L, "Service Desk", "d"), new Team(2L, "Network", "n")));
    }

    private Identity sai(String... groups) {
        return new Identity("u1", "sai@icc.com", "Sai Vivek", "sai@icc.com", List.of(groups));
    }

    private void saves() {
        when(userRepository.save(any(AppUser.class))).thenAnswer(invocation -> {
            AppUser saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                ReflectionTestUtils.setField(saved, "id", 31L);
            }
            return saved;
        });
        when(tokenService.createToken(any(AppUser.class))).thenReturn("the-token");
        when(tokenService.expirySeconds()).thenReturn(3600L);
    }

    @Test
    void aNewPerson_isKept_withTheRoleAndTeamFromTheirGroup_andGetsAToken() {
        when(identityProvider.authenticate("sai@icc.com", "pw")).thenReturn(Optional.of(sai("Network_eicc")));
        when(userRepository.findByUsername("sai@icc.com")).thenReturn(Optional.empty());
        saves();
        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);

        LoginResponse response = service.login(new LoginRequest("sai@icc.com", "pw"));

        verify(userRepository).save(saved.capture());
        assertEquals(Role.SUPPORT_ENGINEER, saved.getValue().getRole());
        assertEquals(2L, saved.getValue().getTeamId());
        assertEquals("u1", saved.getValue().getExternalId());
        assertEquals("the-token", response.token());
        verify(auditService).record(eq(31L), eq("LOGIN_SUCCESS"), eq("USER"), eq(31L), any());
    }

    @Test
    void anExistingPerson_isRefreshedFromServiceNow_keepingTheirId() {
        AppUser existing = new AppUser(5L, "sai@icc.com", "hash", "Old Name", "old@icc.local", Role.EMPLOYEE, null, true);
        when(identityProvider.authenticate("sai@icc.com", "pw")).thenReturn(Optional.of(sai("Service Desk_eicc")));
        when(userRepository.findByUsername("sai@icc.com")).thenReturn(Optional.of(existing));
        saves();

        service.login(new LoginRequest("sai@icc.com", "pw"));

        assertEquals(5L, existing.getId());
        assertEquals("Sai Vivek", existing.getFullName());
        assertEquals(Role.SUPPORT_ENGINEER, existing.getRole());
        assertEquals(1L, existing.getTeamId());
    }

    @Test
    void aWrongLogin_isInvalidCredentials_andAudited() {
        when(identityProvider.authenticate("sai@icc.com", "bad")).thenReturn(Optional.empty());

        assertThrows(InvalidCredentialsException.class, () -> service.login(new LoginRequest("sai@icc.com", "bad")));

        verify(auditService).record(isNull(), eq("LOGIN_FAILED"), eq("USER"), isNull(), any());
        verify(userRepository, never()).save(any());
        verify(tokenService, never()).createToken(any());
    }

    @Test
    void aPersonInNoIcCGroup_isRefusedWithAClearReason_rule7() {
        when(identityProvider.authenticate("sai@icc.com", "pw")).thenReturn(Optional.of(sai("Network", "Database")));

        ForbiddenException e = assertThrows(ForbiddenException.class, () -> service.login(new LoginRequest("sai@icc.com", "pw")));

        assertEquals(true, e.getMessage().contains("_eicc"));
        verify(userRepository, never()).save(any());
    }

    @Test
    void whenServiceNowIsDown_theAnswerIsServiceUnavailable_notAWrongPassword() {
        when(identityProvider.authenticate("sai@icc.com", "pw")).thenThrow(new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null));

        assertThrows(IdentityUnavailableException.class, () -> service.login(new LoginRequest("sai@icc.com", "pw")));

        verify(auditService, never()).record(any(), eq("LOGIN_FAILED"), any(), any(), any());
    }
}
