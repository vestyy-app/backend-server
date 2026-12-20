package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.service.permission.PermissionService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class StoreAuthorizationTest extends AbstractControllerTest {
    @MockitoSpyBean
    private PermissionService permissions;

    @Autowired
    JdbcTemplate jdbc;

    private UUID storeId;

    @BeforeEach
    void createOwnedStore() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        String json = mockMvc.perform(post("/api/account/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Single authorization\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        storeId = UUID.fromString(objectMapper.readTree(json).get("id").asText());
        clearInvocations(permissions);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "not-a-uuid",
                "550e8400-e29b-41d4-a716-44665544000Z",
                "550e8400-e29b-41d4-a716-446655440000-extra"
            })
    void malformedTargetIdsCannotFallBackToAnOwnedSelectedStore(String malformedId) throws Exception {
        long activities = jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Long.class);
        long invitations = jdbc.queryForObject("SELECT COUNT(*) FROM store_invitations", Long.class);
        long grants = jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Long.class);
        String path = "/api/account/stores/" + malformedId;
        List<MockHttpServletRequestBuilder> requests = List.of(
                get(path),
                put(path).content("{\"shopName\":\"Denied\"}"),
                delete(path),
                post(path + "/invitations").content("{\"email\":\"new@example.com\",\"type\":\"MANAGER\"}"),
                put(path + "/members/" + testUser.getId()).content("{\"type\":\"MANAGER\"}"));
        for (MockHttpServletRequestBuilder request : requests) {
            mockMvc.perform(request.with(authenticatedUser(testUser))
                            .header("X-Store-Id", storeId)
                            .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(permissions);
        assertThat(jdbc.queryForObject("SELECT shop_name FROM stores WHERE id=?", String.class, storeId))
                .isEqualTo("Single authorization");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Long.class))
                .isEqualTo(activities);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM store_invitations", Long.class))
                .isEqualTo(invitations);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Long.class))
                .isEqualTo(grants);
    }

    @Test
    void storeUpdateIsAuthorizedOnceByTheEndpointAnnotation() throws Exception {
        mockMvc.perform(put("/api/account/stores/{id}", storeId)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Updated\"}"))
                .andExpect(status().isOk());
        verify(permissions, times(1)).requireStore(storeId, StoreCapability.MANAGE_STORE);
    }

    @Test
    void teamInvitationKeepsBothEndpointAndServiceAuthorization() throws Exception {
        userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("single-check-member")
                .email("member@example.com")
                .firstName("Member")
                .lastName("User")
                .build());
        mockMvc.perform(post("/api/account/stores/{id}/members", storeId)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"member@example.com\",\"type\":\"MANAGER\"}"))
                .andExpect(status().isOk());
        verify(permissions, times(2)).requireStore(storeId, StoreCapability.MANAGE_MEMBERS);
    }

    @Test
    void storeDeletionChecksOwnershipOnceByTheEndpointAnnotation() throws Exception {
        mockMvc.perform(delete("/api/account/stores/{id}", storeId).with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        verify(permissions, times(1)).requireStoreOwner(storeId);
    }
}
