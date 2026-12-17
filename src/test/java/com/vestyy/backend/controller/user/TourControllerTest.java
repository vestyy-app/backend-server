package com.vestyy.backend.controller.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.user.User;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TourControllerTest extends AbstractControllerTest {
    @Test
    void completionIsDurableIdempotentAndScopedToTheAuthenticatedAccount() throws Exception {
        User other = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("tour-other")
                .firstName("Other")
                .lastName("User")
                .email("other-tour@example.com")
                .build());
        mockMvc.perform(get("/api/profile/tour").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.regularCompleted").value(false))
                .andExpect(jsonPath("$.proCompleted").value(false));
        mockMvc.perform(post("/api/profile/tour/REGULAR/complete").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regularCompleted").value(true));
        Instant completed =
                userRepository.findById(testUser.getId()).orElseThrow().getRegularTourCompletedAt();
        mockMvc.perform(post("/api/profile/tour/REGULAR/complete").with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(testUser.getId()).orElseThrow().getRegularTourCompletedAt())
                .isEqualTo(completed);
        assertThat(userRepository.findById(other.getId()).orElseThrow().getRegularTourCompletedAt())
                .isNull();
        mockMvc.perform(get("/api/profile/tour").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regularCompleted").value(true));
    }

    @Test
    void upgradingToProOffersASeparateGuideWithoutResettingThePersonalGuide() throws Exception {
        mockMvc.perform(post("/api/profile/tour/PRO/complete").with(authenticatedUser(testUser)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/profile/tour/REGULAR/complete").with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/profile/upgrade-to-pro").with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/profile/tour").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountType").value("PRO"))
                .andExpect(jsonPath("$.regularCompleted").value(true))
                .andExpect(jsonPath("$.proCompleted").value(false));
        mockMvc.perform(post("/api/profile/tour/PRO/complete").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proCompleted").value(true));
    }

    @Test
    void anonymousRequestsAndInvalidTourTypesAreRejected() throws Exception {
        mockMvc.perform(get("/api/profile/tour")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/profile/tour/REGULAR/complete")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/profile/tour/OWNER/complete").with(authenticatedUser(testUser)))
                .andExpect(status().isBadRequest());
    }
}
