package com.vestyy.backend.controller.common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.json.JsonCompareMode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Load the production management settings, with the usual test infrastructure overrides.
@SpringBootTest(properties = "spring.config.location=file:src/main/resources/application.yaml,classpath:application.yaml")
class HealthEndpointTest extends AbstractControllerTest {

    @Autowired
    private ApplicationContext applicationContext;

    @AfterEach
    void restoreReadiness() {
        AvailabilityChangeEvent.publish(applicationContext, ReadinessState.ACCEPTING_TRAFFIC);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void healthIsAvailableWithoutAuthenticationAndDoesNotExposeDetails(String path) throws Exception {
        String expected = path.equals("/actuator/health")
                ? "{\"status\":\"UP\",\"groups\":[\"liveness\",\"readiness\"]}"
                : "{\"status\":\"UP\"}";
        mockMvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    void readinessRejectsTrafficUntilTheApplicationIsReady() throws Exception {
        AvailabilityChangeEvent.publish(applicationContext, ReadinessState.REFUSING_TRAFFIC);

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"status\":\"OUT_OF_SERVICE\"}", JsonCompareMode.STRICT));
    }

    @Test
    void otherManagementEndpointsRemainProtected() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized());
    }
}
