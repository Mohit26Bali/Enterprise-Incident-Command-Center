package com.icc.assignment.itsm;

import com.icc.assignment.itsm.IdentityProvider.Identity;
import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowException;
import com.icc.servicenow.ServiceNowException.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The login against ServiceNow, with ServiceNow replaced by a mock: no live instance, no password (D9). */
class ServiceNowIdentityProviderTest {

    private ServiceNowClient integration;
    private ServiceNowIdentityProvider provider;

    @BeforeEach
    void setUp() {
        integration = mock(ServiceNowClient.class);
        // The person's own login: only this password is right.
        provider = new ServiceNowIdentityProvider(integration, (user, password) -> "sai@icc.com".equals(user) && "right".equals(password));
        when(integration.findOne("sys_user", "user_name", "sai@icc.com")).thenReturn(Optional.of(Map.of(
                "sys_id", "u1", "user_name", "sai@icc.com", "name", "Sai Vivek", "email", "sai@icc.com", "active", "true", "locked_out", "false")));
        when(integration.query("sys_user_grmember", "user=u1", 100)).thenReturn(List.of(
                Map.of("group", Map.of("value", "g1", "display_value", "Network_eicc")),
                Map.of("group", Map.of("value", "g2", "display_value", "Network"))));
    }

    @Test
    void aRightLogin_returnsThePersonWithTheirGroups() {
        Identity identity = provider.authenticate("sai@icc.com", "right").orElseThrow();

        assertEquals("u1", identity.sysId());
        assertEquals("Sai Vivek", identity.fullName());
        assertEquals("sai@icc.com", identity.email());
        assertEquals(List.of("Network_eicc", "Network"), identity.groups());
    }

    @Test
    void aWrongPassword_isEmpty_andNothingIsReadFromServiceNow() {
        assertTrue(provider.authenticate("sai@icc.com", "wrong").isEmpty());

        verify(integration, never()).findOne(anyString(), anyString(), anyString());
        verify(integration, never()).query(anyString(), anyString(), anyInt());
    }

    @Test
    void aBlankLogin_isEmpty() {
        assertTrue(provider.authenticate("", "right").isEmpty());
        assertTrue(provider.authenticate("sai@icc.com", "").isEmpty());
        assertTrue(provider.authenticate(null, null).isEmpty());
    }

    @Test
    void anInactiveAccount_isEmpty() {
        when(integration.findOne("sys_user", "user_name", "sai@icc.com")).thenReturn(Optional.of(Map.of(
                "sys_id", "u1", "user_name", "sai@icc.com", "name", "Sai Vivek", "email", "sai@icc.com", "active", "false")));

        assertTrue(provider.authenticate("sai@icc.com", "right").isEmpty());
    }

    @Test
    void aLockedAccount_isEmpty() {
        when(integration.findOne("sys_user", "user_name", "sai@icc.com")).thenReturn(Optional.of(Map.of(
                "sys_id", "u1", "user_name", "sai@icc.com", "name", "Sai Vivek", "email", "sai@icc.com", "active", "true", "locked_out", "true")));

        assertTrue(provider.authenticate("sai@icc.com", "right").isEmpty());
    }

    @Test
    void aRightPasswordForAnUnknownUser_isEmpty() {
        when(integration.findOne("sys_user", "user_name", "sai@icc.com")).thenReturn(Optional.empty());

        assertTrue(provider.authenticate("sai@icc.com", "right").isEmpty());
    }

    @Test
    void whenServiceNowIsDown_theFailureIsNotHidden() {
        ServiceNowIdentityProvider down = new ServiceNowIdentityProvider(integration, (user, password) -> {
            throw new ServiceNowException(Kind.UNREACHABLE, 0, "asleep", null);
        });

        assertThrows(ServiceNowException.class, () -> down.authenticate("sai@icc.com", "right"));
    }
}
