package com.icc.assignment.itsm;

import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Switches the login to ServiceNow. Only when icc.identity.mode=servicenow (environment ICC_IDENTITY_MODE).
 * Needs SERVICENOW_URL, SERVICENOW_USER and SERVICENOW_PASSWORD (the integration user) in the environment.
 */
@Configuration
@ConditionalOnProperty(name = "icc.identity.mode", havingValue = "servicenow")
public class ServiceNowIdentityConfiguration {

    @Bean
    public IdentityProvider identityProvider(@Value("${icc.itsm.servicenow.url}") String url,
                                             @Value("${icc.itsm.servicenow.username}") String username,
                                             @Value("${icc.itsm.servicenow.password}") String password) {
        ServiceNowClient integration = ServiceNowClient.create(new ServiceNowConfig(url, username, password));
        // A person's own login: a client built with THEIR user name and password, used for one read.
        return new ServiceNowIdentityProvider(integration,
                (user, pass) -> ServiceNowClient.create(new ServiceNowConfig(url, user, pass)).canAuthenticate());
    }
}
