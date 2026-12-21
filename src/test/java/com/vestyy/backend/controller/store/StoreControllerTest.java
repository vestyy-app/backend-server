package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.security.auth.ApiAuthenticationInterceptor;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class StoreControllerTest extends AbstractControllerTest {
    @Autowired
    StoreRepository stores;

    @Autowired
    JdbcTemplate jdbc;

    private Store shop;
    private User member;

    @BeforeEach
    void createStoreAndMember() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        String body = mockMvc.perform(post("/api/account/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Access lifecycle shop\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        shop = stores.findById(
                        UUID.fromString(objectMapper.readTree(body).get("id").asText()))
                .orElseThrow();
        member = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("team-member")
                .email("member@example.com")
                .firstName("Team")
                .lastName("Member")
                .build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"OWNER", "MANAGER"})
    void settingsAreAvailableToOwnersAndRegularManagers(String role) throws Exception {
        User actor = testUser;
        if (role.equals("MANAGER")) {
            assign("MANAGER");
            actor = member;
        }
        mockMvc.perform(get("/api/account/stores/{id}", shop.getId()).with(authenticatedUser(actor)))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(request().attribute(ApiAuthenticationInterceptor.LOG_USER_ID_ATTRIBUTE, actor.getId()))
                .andExpect(request().attribute(ApiAuthenticationInterceptor.LOG_STORE_ID_ATTRIBUTE, shop.getId()))
                .andExpect(jsonPath("$.id").value(shop.getId().toString()))
                .andExpect(jsonPath("$.slug").value(shop.getSlug()))
                .andExpect(jsonPath("$.shopName").value(shop.getShopName()))
                .andExpect(jsonPath("$.includeOpeningHours").value(false));
    }

    @Test
    void settingsRejectUnrelatedUsers() throws Exception {
        mockMvc.perform(get("/api/account/stores/{id}", shop.getId()).with(authenticatedUser(member)))
                .andExpect(status().isForbidden());
    }

    private void assign(String type) throws Exception {
        assignAcceptedStoreMember(shop.getId(), member, type);
    }

    private Listing item(User creator, Store store, String title) {
        Listing listing = createTestListing(title, creator, testCity, testCategory);
        listing.setStore(store);
        return listingRepository.saveAndFlush(listing);
    }

    private String details(String title) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "title",
                title,
                "description",
                "Listing details",
                "price",
                100,
                "quantity",
                1,
                "condition",
                "GOOD",
                "cityIds",
                new UUID[] {testCity.getId()},
                "categoryId",
                testCategory.getId(),
                "contactTypes",
                new String[] {"MEETUP"}));
    }

    private long grantCount() {
        return jdbc.queryForObject(
                "select count(*) from permissions where resource_type = 'STORE' and resource_id =" + " ?",
                Long.class,
                shop.getId());
    }

    @Nested
    class PermissionChanges {
        @Test
        void repeatedAssignmentIsIdempotentAndRevocationIsImmediate() throws Exception {
            assign("MANAGER");
            assign("MANAGER");
            assertThat(grantCount()).isEqualTo(2);
            mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", shop.getId(), member.getId())
                            .with(authenticatedUser(testUser)))
                    .andExpect(status().isNoContent());
            mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", shop.getId(), member.getId())
                            .with(authenticatedUser(testUser)))
                    .andExpect(status().isNoContent());
            mockMvc.perform(get("/api/account/stores/current")
                            .with(authenticatedUser(member))
                            .header("X-Store-Id", shop.getId()))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/account/stores").with(authenticatedUser(member)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(0));
            assertThat(grantCount()).isEqualTo(1);
        }

        @ParameterizedTest
        @ValueSource(strings = {"OWNER", "MANAGER"})
        void neitherOwnersNorManagersCanDemoteTheStoreOwner(String actorRole) throws Exception {
            assign("MANAGER");
            long activities = jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Long.class);
            User actor = actorRole.equals("OWNER") ? testUser : member;
            mockMvc.perform(put("/api/account/stores/{id}/members/{userId}", shop.getId(), testUser.getId())
                            .with(authenticatedUser(actor))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"type\":\"MANAGER\"}"))
                    .andExpect(status().isConflict());
            assertThat(stores.findById(shop.getId()).orElseThrow().getOwner().getId())
                    .isEqualTo(testUser.getId());
            assertThat(jdbc.queryForObject(
                            "SELECT permission_type FROM permissions WHERE resource_id=? AND user_id=?",
                            String.class,
                            shop.getId(),
                            testUser.getId()))
                    .isEqualTo("OWNER");
            assertThat(jdbc.queryForObject(
                            "SELECT permission_type FROM permissions WHERE resource_id=? AND user_id=?",
                            String.class,
                            shop.getId(),
                            member.getId()))
                    .isEqualTo("MANAGER");
            assertThat(grantCount()).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Long.class))
                    .isEqualTo(activities);
        }

        @Test
        void managerCannotRemoveTheOwnerOrGrantOwnership() throws Exception {
            assign("MANAGER");
            mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", shop.getId(), testUser.getId())
                            .with(authenticatedUser(member)))
                    .andExpect(status().isConflict());
            mockMvc.perform(post("/api/account/stores/{id}/members", shop.getId())
                            .with(authenticatedUser(member))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"member@example.com\",\"type\":\"OWNER\"}"))
                    .andExpect(status().isBadRequest());
            assertThat(stores.findById(shop.getId()).orElseThrow().getOwner().getId())
                    .isEqualTo(testUser.getId());
            assertThat(grantCount()).isEqualTo(2);
        }
    }

    @Nested
    class ResourceIsolation {
        @Test
        void personalListingRequiresPersonalContextEvenForItsCreator() throws Exception {
            assign("MANAGER");
            Listing personal = createTestListing("Personal item", member, testCity, testCategory);
            mockMvc.perform(put("/api/listings/{id}", personal.getId())
                            .with(authenticatedUser(member))
                            .header("X-Store-Id", shop.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(details("Wrong context")))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put("/api/listings/{id}", personal.getId())
                            .with(authenticatedUser(member))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(details("Personal edit")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.storeId").doesNotExist());
        }

        @Test
        void storePathCannotBorrowAuthorityFromADifferentSelectedStore() throws Exception {
            Store foreign = secondStore();
            mockMvc.perform(put("/api/account/stores/{id}", foreign.getId())
                            .with(authenticatedUser(testUser))
                            .header("X-Store-Id", shop.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"shopName\":\"Hijacked\"}"))
                    .andExpect(status().isForbidden());
            assertThat(stores.findById(foreign.getId()).orElseThrow().getShopName())
                    .isEqualTo("Foreign store");
        }

        @Test
        void managersMustSelectTheCorrectStoreEvenWhenTheyCreatedBothStoresListings() throws Exception {
            assign("MANAGER");
            Store second = secondStore();
            jdbc.update(
                    "insert into permissions"
                            + " (id,user_id,resource_type,resource_id,permission_type,created_at)"
                            + " values (?,?,'STORE',?,'MANAGER',CURRENT_TIMESTAMP)",
                    UUID.randomUUID(),
                    member.getId(),
                    second.getId());
            Listing listing = item(member, second, "Second store item");
            mockMvc.perform(put("/api/listings/{id}", listing.getId())
                            .with(authenticatedUser(member))
                            .header("X-Store-Id", shop.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(details("Wrong store")))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put("/api/listings/{id}", listing.getId())
                            .with(authenticatedUser(member))
                            .header("X-Store-Id", second.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(details("Correct store")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.storeId").value(second.getId().toString()));
        }

        private Store secondStore() {
            User owner = userRepository.saveAndFlush(User.builder()
                    .id(UUID.randomUUID())
                    .slug("another-owner")
                    .email("another-owner@example.com")
                    .firstName("Another")
                    .lastName("Owner")
                    .build());
            return stores.saveAndFlush(Store.builder()
                    .id(UUID.randomUUID())
                    .owner(owner)
                    .slug("foreign-store")
                    .shopName("Foreign store")
                    .build());
        }
    }

    @Nested
    class Validation {
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "{}",
                    "{\"email\":\"\"}",
                    "{\"email\":\"not-an-email\"}",
                    "{\"email\":\"member@example.com\",\"type\":\"OWNER\"}",
                    "{\"email\":\"member@example.com\",\"type\":\"ADMIN\"}"
                })
        void invalidTeamRequestsDoNotCreatePermissions(String body) throws Exception {
            mockMvc.perform(post("/api/account/stores/{id}/members", shop.getId())
                            .with(authenticatedUser(testUser))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
            assertThat(grantCount()).isEqualTo(1);
        }

        @Test
        void missingUserGetsAnInvitationWithoutCreatingAPermission() throws Exception {
            mockMvc.perform(post("/api/account/stores/{id}/members", shop.getId())
                            .with(authenticatedUser(testUser))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"missing@example.com\",\"type\":\"MANAGER\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PENDING"));
            assertThat(grantCount()).isEqualTo(1);
        }
    }

    @Nested
    class Authentication {
        @ParameterizedTest
        @ValueSource(strings = {"UPDATE", "DELETE", "LIST_MEMBERS", "ADD_MEMBER", "REMOVE_MEMBER"})
        void anonymousStoreAdministrationIsRejected(String operation) throws Exception {
            MockHttpServletRequestBuilder request = switch (operation) {
                case "UPDATE" -> put("/api/account/stores/{id}", shop.getId()).content("{\"shopName\":\"Denied\"}");
                case "DELETE" -> delete("/api/account/stores/{id}", shop.getId());
                case "LIST_MEMBERS" -> get("/api/account/stores/{id}/members", shop.getId());
                case "ADD_MEMBER" ->
                    post("/api/account/stores/{id}/members", shop.getId())
                            .content("{\"email\":\"member@example.com\"}");
                case "REMOVE_MEMBER" ->
                    delete("/api/account/stores/{id}/members/{userId}", shop.getId(), member.getId());
                default -> throw new IllegalArgumentException(operation);
            };
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
            assertThat(stores.existsById(shop.getId())).isTrue();
            assertThat(grantCount()).isEqualTo(1);
        }
    }
}
