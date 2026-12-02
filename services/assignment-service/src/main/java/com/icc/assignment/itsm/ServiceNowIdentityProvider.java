package com.icc.assignment.itsm;

import com.icc.servicenow.ServiceNowClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;

/**
 * Checks a login against ServiceNow, then reads the person and their groups.
 * Two logins are involved, on purpose:
 * 1. the person's OWN login proves who they are (the loginChecker, one small read with their password);
 * 2. the integration user (the client) then reads their record and group memberships, which the person may not be allowed to read.
 * The person's password is never stored and never logged.
 */
public class ServiceNowIdentityProvider implements IdentityProvider {

    private final ServiceNowClient integration;
    private final BiPredicate<String, String> loginChecker;

    public ServiceNowIdentityProvider(ServiceNowClient integration, BiPredicate<String, String> loginChecker) {
        this.integration = integration;
        this.loginChecker = loginChecker;
    }

    @Override
    public Optional<Identity> authenticate(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            return Optional.empty();
        }
        // The password is checked first: a wrong login learns nothing about the account.
        if (!loginChecker.test(username, password)) {
            return Optional.empty();
        }
        Optional<Map<String, Object>> found = integration.findOne("sys_user", "user_name", username);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> user = found.get();
        if (!"true".equals(ServiceNowClient.valueOf(user.get("active"))) || "true".equals(ServiceNowClient.valueOf(user.get("locked_out")))) {
            return Optional.empty();
        }
        String sysId = ServiceNowClient.sysId(user);
        List<String> groups = integration.query("sys_user_grmember", "user=" + sysId, 100).stream()
                .map(row -> ServiceNowClient.displayOf(row.get("group")))
                .filter(name -> name != null && !name.isBlank())
                .toList();

        String userName = ServiceNowClient.valueOf(user.get("user_name"));
        String name = ServiceNowClient.valueOf(user.get("name"));
        String email = ServiceNowClient.valueOf(user.get("email"));
        return Optional.of(new Identity(sysId,
                userName == null ? username : userName,
                name == null || name.isBlank() ? username : name,
                email == null || email.isBlank() ? username : email,
                groups));
    }
}
