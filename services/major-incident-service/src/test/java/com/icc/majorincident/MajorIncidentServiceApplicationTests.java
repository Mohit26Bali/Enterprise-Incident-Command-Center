package com.icc.majorincident;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Needs the local MySQL (schema icc_major_incident) and DB_PASSWORD in the environment.
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "JWT_SECRET=major-incident-context-test-secret-12345",
        // placeholders: the context only needs the settings to be present, nothing is called
        "icc.itsm.servicenow.url=https://example.invalid",
        "icc.itsm.servicenow.username=test",
        "icc.itsm.servicenow.password=test",
        "icc.itsm.servicenow.major-incident-api=/api/test/icc_major_incident"
})
class MajorIncidentServiceApplicationTests {

    @Test
    void contextLoads() {
    }
}
