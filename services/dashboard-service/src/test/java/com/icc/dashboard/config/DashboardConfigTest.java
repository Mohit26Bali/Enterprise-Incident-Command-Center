package com.icc.dashboard.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The limits of application.yml really apply to the circuit breakers the dashboard creates. */
@SpringBootTest(properties = {"eureka.client.enabled=false", "JWT_SECRET=dashboard-config-test-secret-dashboard-1234"})
class DashboardConfigTest {

    @Autowired
    private CircuitBreakerFactory<?, ?> circuitBreakers;

    @Test
    void aCallOfSomeSecondsIsNotCutOff() {
        String answer = circuitBreakers.create("slow").run(() -> {
            try {
                Thread.sleep(2500);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return "answered";
        }, Throwable::toString);

        assertEquals("answered", answer);
    }

    @Test
    void afterFiveFailuresTheServiceIsNotAskedForAWhile() {
        AtomicInteger asked = new AtomicInteger();
        for (int i = 0; i < 8; i++) {
            circuitBreakers.create("broken").run(() -> {
                asked.incrementAndGet();
                throw new IllegalStateException("down");
            }, failure -> null);
        }

        assertEquals(5, asked.get());
    }
}
