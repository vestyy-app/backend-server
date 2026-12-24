package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.entity.enums.NotificationType;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.repository.store.StoreRepository;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

class StorePermissionsIT extends AbstractControllerTest {
    @Autowired
    StoreRepository stores;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    NotificationRepository notifications;

    @Test
    void removalNotifiesTheRemovedMemberOnceAndRevokesAccess() throws Exception {
        Store store = shop();
        User manager = regular("removed-manager");
        assign(store, manager);
        clearInvocations(publisher);
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", store.getId(), manager.getId())
                            .with(authenticatedUser(testUser)))
                    .andExpect(status().isNoContent());
        }
        assertThat(notifications.findAll())
                .filteredOn(n -> n.getType() == NotificationType.STORE_MEMBER_REMOVED)
                .singleElement()
                .satisfies(n -> {
                    assertThat(n.getUserId()).isEqualTo(manager.getId());
                    assertThat(n.getListingId()).isNull();
                    assertThat(n.getPayload())
                            .containsEntry("storeId", store.getId().toString())
                            .containsEntry("storeName", store.getShopName());
                });
        verify(publisher)
                .dispatchNotificationEvent(argThat(n -> n.getType() == NotificationType.STORE_MEMBER_REMOVED
                        && n.getUserId().equals(manager.getId())));
        mockMvc.perform(get("/api/account/stores/current")
                        .header("X-Store-Id", store.getId())
                        .with(authenticatedUser(manager)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/notifications").with(authenticatedUser(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].type").value("store-member-removed"));
    }

    @Test
    void removalPublicationFailureRestoresMembershipAndAllowsRetry() throws Exception {
        Store store = shop();
        User manager = regular("retry-manager");
        assign(store, manager);
        when(publisher.dispatchNotificationEvent(any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Unavailable")));
        assertThatThrownBy(() -> mockMvc.perform(
                        delete("/api/account/stores/{id}/members/{userId}", store.getId(), manager.getId())
                                .with(authenticatedUser(testUser))))
                .hasRootCauseInstanceOf(IllegalStateException.class);
        mockMvc.perform(get("/api/account/stores/current")
                        .header("X-Store-Id", store.getId())
                        .with(authenticatedUser(manager)))
                .andExpect(status().isOk());
        assertThat(notifications.findAll()).noneMatch(n -> n.getType() == NotificationType.STORE_MEMBER_REMOVED);
        when(publisher.dispatchNotificationEvent(any())).thenReturn(CompletableFuture.completedFuture(null));
        mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", store.getId(), manager.getId())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        assertThat(notifications.findAll())
                .filteredOn(n -> n.getType() == NotificationType.STORE_MEMBER_REMOVED)
                .hasSize(1);
    }

    private User regular(String name) {
        return userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug(name)
                .email(name + "@example.com")
                .firstName(name)
                .lastName("User")
                .build());
    }

    private Store shop() {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        return stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(testUser)
                .slug("shop-" + UUID.randomUUID())
                .shopName("Team Shop")
                .build());
    }

    private void assign(Store shop, User manager) throws Exception {
        assignAcceptedStoreMember(shop.getId(), manager, "MANAGER");
    }

    @Test
    void creationPersistsAnOwnerGrantAndStoreDeletionRemovesAllResourceGrants() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        String json = mockMvc.perform(post("/api/account/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Permission resource\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(objectMapper.readTree(json).get("id").asText());
        assertThat(jdbc.queryForObject(
                        "select permission_type from permissions where user_id = ? and"
                                + " resource_type = 'STORE' and resource_id = ?",
                        String.class,
                        testUser.getId(),
                        id))
                .isEqualTo("OWNER");
        User manager = regular("resource-manager");
        mockMvc.perform(post("/api/account/stores/{id}/members", id)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"resource-manager@example.com\"}"))
                .andExpect(status().isOk());
        acceptStoreInvitation(manager, id);
        assertThat(jdbc.queryForObject(
                        "select permission_type from permissions where user_id = ? and"
                                + " resource_type = 'STORE' and resource_id = ?",
                        String.class,
                        manager.getId(),
                        id))
                .isEqualTo("MANAGER");
        mockMvc.perform(get("/api/account/stores/{id}/members", id).with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(delete("/api/account/stores/{id}", id).with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject(
                        "select count(*) from permissions where resource_type = 'STORE' and" + " resource_id = ?",
                        Long.class,
                        id))
                .isZero();
    }

    @Test
    void grantsAreScopedToTheResourceAndCannotInventStoreOwnership() throws Exception {
        Store first = shop();
        User manager = regular("scoped-manager");
        assign(first, manager);
        User otherOwner = regular("second-owner");
        Store second = stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(otherOwner)
                .slug("second-resource")
                .shopName("Another store")
                .build());
        mockMvc.perform(get("/api/account/stores/current")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", second.getId()))
                .andExpect(status().isForbidden());
        // Ownership still has to agree with the resource's authoritative owner.
        jdbc.update(
                "insert into permissions (id, user_id, resource_type, resource_id, permission_type,"
                        + " created_at) values (?, ?, 'STORE', ?, 'OWNER', CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                manager.getId(),
                second.getId());
        mockMvc.perform(get("/api/account/stores/current")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", second.getId()))
                .andExpect(status().isForbidden());
    }

    @Test
    void managerCanManageAssignedStoreAndTeamButCannotDeleteStore() throws Exception {
        Store shop = shop();
        User manager = regular("manager"), stranger = regular("stranger");
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        assign(shop, manager);
        assign(shop, manager); // idempotent
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role").value("MANAGER"));
        mockMvc.perform(get("/api/account/stores/current")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/account/stores/current")
                        .with(authenticatedUser(stranger))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/account/stores/{id}", shop.getId())
                        .with(authenticatedUser(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Updated by manager\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/account/stores/{id}/members", shop.getId()).with(authenticatedUser(manager)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/account/stores/{id}/members", shop.getId())
                        .with(authenticatedUser(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"stranger@example.com\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/account/stores/{id}", shop.getId()).with(authenticatedUser(manager)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/account/stores")
                        .with(authenticatedUser(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"No\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", shop.getId(), testUser.getId())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", shop.getId(), manager.getId())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/account/stores/current")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/profile").with(authenticatedUser(manager))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                        "select count(*) from store_activity where actor_id = ? and action" + " = 'STORE_SAVED'",
                        Long.class,
                        manager.getId()))
                .isZero();
    }

    @Test
    void deletingManagerAccountPreservesStoreAndOwnerCanDeleteStore() throws Exception {
        Store shop = shop();
        User manager = regular("departing-manager");
        assign(shop, manager);
        userRepository.deleteById(manager.getId());
        userRepository.flush();
        assertThat(stores.existsById(shop.getId())).isTrue();
        mockMvc.perform(get("/api/account/stores/{id}/members", shop.getId()).with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(delete("/api/account/stores/{id}", shop.getId()).with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        assertThat(stores.existsById(shop.getId())).isFalse();
        assertThat(jdbc.queryForObject(
                        "select count(*) from store_activity where store_id = ? and action" + " = 'STORE_DELETED'",
                        Long.class,
                        shop.getId()))
                .isEqualTo(1L);
    }

    @Test
    void managerCreatesStoreListingsHandlesOffersAndChatsAndLosesAccessAfterRemoval() throws Exception {
        Store shop = shop();
        User manager = regular("manager"), buyer = regular("buyer"), outsider = regular("outsider");
        assign(shop, manager);
        String listingRequest = """
                {"title":"Team listing","description":"Team item","price":100,"quantity":1,"condition":"GOOD",
                 "cityIds":["%s"],"categoryId":"%s","contactTypes":["MEETUP"]}
                """.formatted(testCity.getId(), testCategory.getId());
        String listingBody = mockMvc.perform(post("/api/listings")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(listingRequest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storeId").value(shop.getId().toString()))
                .andExpect(jsonPath("$.userId").value(manager.getId().toString()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID listingId =
                UUID.fromString(objectMapper.readTree(listingBody).get("id").asText());
        assertThat(jdbc.queryForObject("select user_id from listings where id = ?", UUID.class, listingId))
                .isEqualTo(manager.getId());
        mockMvc.perform(get("/api/listings/pending")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].userId").value(manager.getId().toString()))
                .andExpect(jsonPath("$.items[0].seller.id").value(shop.getId().toString()));
        mockMvc.perform(get("/api/listings/pending").with(authenticatedUser(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        // Assets are asynchronous; advance this fixture to a sellable state.
        Listing listing = listingRepository.findById(listingId).orElseThrow();
        listing.setStatus(ListingStatus.AVAILABLE);
        listingRepository.saveAndFlush(listing);
        String offerBody = mockMvc.perform(post("/api/listings/{id}/offers", listingId)
                        .with(authenticatedUser(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"price\":90,\"deliveryTypes\":[\"MEETUP\"],\"message\":\"Interested\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String offerId = objectMapper.readTree(offerBody).get("id").asText();
        mockMvc.perform(get("/api/offers/received").with(authenticatedUser(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/offers/received")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(put("/api/listings/{id}/offers/{offerId}/accept", listingId, offerId)
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk());
        String chatsBody = mockMvc.perform(
                        get("/api/chats").with(authenticatedUser(manager)).header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].ownerName").value("Team Shop"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String chatId =
                objectMapper.readTree(chatsBody).get("items").get(0).get("id").asText();
        mockMvc.perform(get("/api/chats").with(authenticatedUser(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/chats/{id}", chatId).with(authenticatedUser(outsider)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/chats/{id}/messages", chatId)
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Hello from the team\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.senderId").value(manager.getId().toString()));
        mockMvc.perform(get("/api/chats/{id}/messages", chatId).with(authenticatedUser(buyer)))
                .andExpect(status().isOk());
        verify(publisher, atLeastOnce()).dispatchEvent(any(), eq(manager.getId()));
        mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", shop.getId(), manager.getId())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        clearInvocations(publisher);
        mockMvc.perform(get("/api/chats/{id}", chatId)
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/chats/{id}/messages", chatId)
                        .with(authenticatedUser(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"After removal\"}"))
                .andExpect(status().isCreated());
        verify(publisher, never()).dispatchEvent(any(), eq(manager.getId()));
        assertThat(jdbc.queryForObject(
                        "select count(*) from notifications where user_id = ? and" + " listing_id = ?",
                        Long.class,
                        manager.getId(),
                        listingId))
                .isZero();
        userRepository.deleteById(manager.getId());
        userRepository.flush();
        assertThat(listingRepository.existsById(listingId)).isTrue();
        assertThat(jdbc.queryForObject("select user_id from listings where id = ?", UUID.class, listingId))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "select s.owner_id from listings l join stores s on s.id =" + " l.store_id where l.id = ?",
                        UUID.class,
                        listingId))
                .isEqualTo(testUser.getId());
        assertThat(jdbc.queryForObject(
                        "select count(*) from information_schema.columns where"
                                + " lower(table_name) = 'listings' and lower(column_name) in"
                                + " ('owner_user_id', 'created_by_user_id')",
                        Long.class))
                .isZero();
    }
}
