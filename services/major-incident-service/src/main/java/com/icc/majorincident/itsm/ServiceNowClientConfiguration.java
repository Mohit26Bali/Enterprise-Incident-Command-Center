package com.icc.majorincident.itsm;

import com.icc.servicenow.ServiceNowClient;
import com.icc.servicenow.ServiceNowConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Builds the ServiceNow client from the environment (SERVICENOW_URL, SERVICENOW_USER, SERVICENOW_PASSWORD), only when the major incidents live
 * in ServiceNow (D48). The password is never written to a log: ServiceNowConfig hides it.
 */
@Configuration
public class ServiceNowClientConfiguration {

    @Bean
    public ServiceNowClient serviceNowClient(@Value("${icc.itsm.servicenow.url}") String url,
                                             @Value("${icc.itsm.servicenow.username}") String username,
                                             @Value("${icc.itsm.servicenow.password}") String password) {
        if (url.isBlank() || username.isBlank() || password.isBlank()) {
            throw new IllegalStateException("The major incidents live in ServiceNow, but SERVICENOW_URL, SERVICENOW_USER or SERVICENOW_PASSWORD is not set");
        }
        return ServiceNowClient.create(new ServiceNowConfig(url, username, password));
    }
}
