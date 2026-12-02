package com.icc.assignment.service;

import com.icc.assignment.dto.LoginRequest;
import com.icc.assignment.dto.LoginResponse;
import com.icc.assignment.entity.AppUser;
import com.icc.assignment.exception.InvalidCredentialsException;
import com.icc.assignment.mapper.UserMapper;
import com.icc.assignment.repository.AppUserRepository;
import com.icc.common.audit.AuditService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.icc.assignment.entity.Team;
import com.icc.assignment.exception.IdentityUnavailableException;
import com.icc.assignment.itsm.IdentityProvider;
import com.icc.assignment.repository.TeamRepository;
import com.icc.common.error.ForbiddenException;
import com.icc.servicenow.ServiceNowException;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class AuthService {

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final UserMapper userMapper;
    private final AuditService auditService;

    // Set only when the login is checked in ServiceNow (icc.identity.mode=servicenow); otherwise null and the local table is used.
    private final IdentityProvider identityProvider;
    private final TeamRepository teamRepository;
    private final GroupRoleResolver groupRoleResolver;

    /** The login checked against the local table (the default). */
    public AuthService(AppUserRepository userRepository, PasswordEncoder passwordEncoder,
                       TokenService tokenService, UserMapper userMapper, AuditService auditService) {
        this(userRepository, passwordEncoder, tokenService, userMapper, auditService, Optional.empty(), null, null);
    }

    @Autowired
    public AuthService(AppUserRepository userRepository, PasswordEncoder passwordEncoder,
                       TokenService tokenService, UserMapper userMapper, AuditService auditService,
                       Optional<IdentityProvider> identityProvider, TeamRepository teamRepository,
                       GroupRoleResolver groupRoleResolver) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.userMapper = userMapper;
        this.auditService = auditService;
        this.identityProvider = identityProvider.orElse(null);
        this.teamRepository = teamRepository;
        this.groupRoleResolver = groupRoleResolver;
    }

    // Not @Transactional on purpose: the LOGIN_FAILED audit row must survive the exception below.
    public LoginResponse login(LoginRequest request) {
        if (identityProvider != null) {
            return loginWithServiceNow(request);
        }
        return loginWithLocalTable(request);
    }

    /**
     * D43: ServiceNow decides who the person is and which groups they are in. ICC only turns the groups into a role,
     * keeps a numeric id for the person (the other services refer to people by that id) and issues the JWT as before.
     */
    private LoginResponse loginWithServiceNow(LoginRequest request) {
        IdentityProvider.Identity identity;
        try {
            identity = identityProvider.authenticate(request.username(), request.password()).orElse(null);
        } catch (ServiceNowException e) {
            throw new IdentityUnavailableException();
        }
        if (identity == null) {
            auditService.record(null, "LOGIN_FAILED", "USER", null, "Failed login attempt");
            throw new InvalidCredentialsException();
        }
        Map<String, Long> teamIds = teamRepository.findAll().stream().collect(Collectors.toMap(Team::getName, Team::getId));
        GroupRoleResolver.Resolved resolved = groupRoleResolver.resolve(identity.groups(), teamIds).orElse(null);
        if (resolved == null) {
            // Rule 7: a person must be in a group, and the group must carry a role.
            auditService.record(null, "LOGIN_FAILED", "USER", null, "No ICC group in ServiceNow");
            throw new ForbiddenException("Your ServiceNow account is in no ICC group, so it has no role here. "
                    + "Ask an administrator to add it to one of the groups that end with _eicc.");
        }
        AppUser user = userRepository.findByUsername(identity.userName())
                .map(existing -> {
                    existing.refreshFromServiceNow(identity.fullName(), identity.email(), resolved.role(), resolved.teamId(), identity.sysId());
                    return userRepository.save(existing);
                })
                .orElseGet(() -> userRepository.save(new AppUser(identity.userName(), identity.fullName(), identity.email(),
                        resolved.role(), resolved.teamId(), identity.sysId())));
        auditService.record(user.getId(), "LOGIN_SUCCESS", "USER", user.getId(), "Checked in ServiceNow");
        return new LoginResponse(tokenService.createToken(user), "Bearer",
                tokenService.expirySeconds(), userMapper.toResponse(user));
    }

    private LoginResponse loginWithLocalTable(LoginRequest request) {
        AppUser user = userRepository.findByUsername(request.username()).orElse(null);

        boolean valid = user != null
                && user.isActive()
                && passwordEncoder.matches(request.password(), user.getPasswordHash());

        if (!valid) {
            Long userId = user != null ? user.getId() : null;
            auditService.record(null, "LOGIN_FAILED", "USER", userId, "Failed login attempt");
            throw new InvalidCredentialsException();
        }

        auditService.record(user.getId(), "LOGIN_SUCCESS", "USER", user.getId(), null);
        return new LoginResponse(tokenService.createToken(user), "Bearer",
                tokenService.expirySeconds(), userMapper.toResponse(user));
    }
}
