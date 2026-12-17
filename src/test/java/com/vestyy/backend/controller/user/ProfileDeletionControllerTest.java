package com.vestyy.backend.controller.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.service.asset.S3AssetsService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDeleteUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;

class ProfileDeletionControllerTest extends AbstractControllerTest {
    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StoreRepository stores;

    @Autowired
    PlatformTransactionManager transactions;

    @MockitoBean
    S3AssetsService assets;

    @Test
    void deletesOnlyTheAuthenticatedAccountAndItsDependentData() throws Exception {
        User other = otherUser("other@example.com");
        User third = otherUser("third@example.com");
        Listing ownedListing = createTestListing("Mine", testUser, testCity, testCategory);
        Listing otherListing = createTestListing("Other listing", other, testCity, testCategory);
        addAccountData(testUser, otherListing);
        addAccountData(other, ownedListing);
        UUID ownedChat = addConversation(other, ownedListing);
        UUID sentChat = addConversation(testUser, otherListing);
        UUID unrelatedChat = addConversation(third, otherListing);
        jdbc.update(
                "insert into listing_asset_keys (listing_id, position, asset_key) values (?, 0, ?)",
                ownedListing.getId(),
                UUID.randomUUID());
        jdbc.update(
                "insert into listing_sizes (listing_id, size_id) values (?, ?)",
                ownedListing.getId(),
                testSize.getId());
        doAnswer(invocation -> {
                    assertThat(userRepository.existsById(testUser.getId())).isFalse();
                    assertThat(listingRepository.existsById(ownedListing.getId()))
                            .isFalse();
                    return null;
                })
                .when(assets)
                .deleteUserAssets(testUser.getId());

        // A supplied target ID is ignored: the authenticated subject is the only deletion target.
        mockMvc.perform(delete("/api/profile")
                        .with(authenticatedUser(testUser))
                        .queryParam("userId", other.getId().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"" + other.getId() + "\"}"))
                .andExpect(status().isNoContent());

        assertThat(userRepository.existsById(testUser.getId())).isFalse();
        assertThat(userRepository.existsById(other.getId())).isTrue();
        assertThat(userRepository.existsById(third.getId())).isTrue();
        assertThat(listingRepository.existsById(ownedListing.getId())).isFalse();
        assertThat(listingRepository.existsById(otherListing.getId())).isTrue();
        for (String table : new String[] {"pins", "user_preferences", "notifications"}) {
            assertThat(countForUser(table, testUser.getId())).isZero();
            assertThat(countForUser(table, other.getId())).isEqualTo(1);
        }
        assertThat(countForUser("favorites", testUser.getId())).isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from listing_asset_keys where listing_id = ?",
                        Integer.class,
                        ownedListing.getId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from listing_sizes where listing_id = ?", Integer.class, ownedListing.getId()))
                .isZero();
        assertThat(jdbc.queryForList("select id from chats", UUID.class)).containsExactly(unrelatedChat);
        assertThat(jdbc.queryForList("select chat_id from messages", UUID.class))
                .containsExactly(unrelatedChat);
        assertThat(jdbc.queryForObject("select count(*) from offers", Integer.class))
                .isEqualTo(1);
        assertThat(ownedChat).isNotEqualTo(sentChat);
        verify(cognitoClient)
                .adminDeleteUser(AdminDeleteUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username(testUser.getId().toString())
                        .build());
        verify(assets).deleteUserAssets(testUser.getId());
        verify(assets).deleteListingAssets(ownedListing.getId());
        verifyNoMoreInteractions(assets);
        mockMvc.perform(get("/api/profile").with(authenticatedUser(testUser))).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/profile").with(authenticatedUser(other))).andExpect(status().isOk());
    }

    @Test
    void requiresAuthenticationAndHasNoDeleteByIdRoute() throws Exception {
        mockMvc.perform(delete("/api/profile")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/profile/{id}", testUser.getId()).with(authenticatedUser(testUser)))
                .andExpect(status().isNotFound());
        assertThat(userRepository.existsById(testUser.getId())).isTrue();
        verifyNoInteractions(cognitoClient, assets);
    }

    @Test
    void rejectsMissingUserEvenWhenTokenEmailMatchesAnotherAccount() throws Exception {
        mockMvc.perform(delete("/api/profile")
                        .with(SecurityMockMvcRequestPostProcessors.jwt()
                                .jwt(jwt -> jwt.subject(UUID.randomUUID().toString())
                                        .claim("email", TEST_EMAIL))))
                .andExpect(status().isUnauthorized());
        assertThat(userRepository.existsById(testUser.getId())).isTrue();
        verifyNoInteractions(cognitoClient, assets);
    }

    @Test
    void cognitoFailureRollsBackAllLocalDeletionAndPreservesAssets() throws Exception {
        Listing listing = createTestListing("Mine", testUser, testCity, testCategory);
        addAccountData(testUser, listing);
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(CognitoIdentityProviderException.builder()
                        .statusCode(503)
                        .message("Unavailable")
                        .build());

        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isServiceUnavailable());

        assertThat(userRepository.existsById(testUser.getId())).isTrue();
        assertThat(listingRepository.existsById(listing.getId())).isTrue();
        for (String table : new String[] {"pins", "user_preferences", "notifications", "favorites"}) {
            assertThat(countForUser(table, testUser.getId())).isEqualTo(1);
        }
        verifyNoInteractions(assets);
    }

    @Test
    void alreadyMissingCognitoIdentityStillDeletesTheLocalProfile() throws Exception {
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(UserNotFoundException.builder()
                        .message("Already deleted")
                        .build());
        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        assertThat(userRepository.existsById(testUser.getId())).isFalse();
        verify(assets).deleteUserAssets(testUser.getId());
    }

    @Test
    void assetFailuresDoNotFailCommittedDeletionOrSkipOtherPrefixes() throws Exception {
        Listing listing = createTestListing("Mine", testUser, testCity, testCategory);
        doThrow(new IllegalStateException("Storage unavailable")).when(assets).deleteUserAssets(testUser.getId());
        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        assertThat(userRepository.existsById(testUser.getId())).isFalse();
        verify(assets).deleteListingAssets(listing.getId());
    }

    @Test
    void databaseRollbackNeverDeletesAssets() {
        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            try {
                mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                        .andExpect(status().isNoContent());
            } catch (Exception failure) {
                throw new RuntimeException(failure);
            }
            verifyNoInteractions(assets);
            transaction.setRollbackOnly();
        });
        assertThat(userRepository.existsById(testUser.getId())).isTrue();
        verifyNoInteractions(assets);
    }

    @Test
    void deletingPersonalListingsBeforeUserCascadesToDependents() {
        User other = otherUser("cascade-other@example.com");
        Listing owned = createTestListing("Deleted seller listing", testUser, testCity, testCategory);
        Listing secondOwned = createTestListing("Another deleted seller listing", testUser, testCity, testCategory);
        Listing unrelated = createTestListing("Other seller listing", other, testCity, testCategory);
        addAccountData(other, owned);
        addConversation(other, owned);
        jdbc.update(
                "insert into listing_asset_keys (listing_id, position, asset_key) values (?, 0, ?)",
                owned.getId(),
                UUID.randomUUID());
        jdbc.update("insert into listing_sizes (listing_id, size_id) values (?, ?)", owned.getId(), testSize.getId());
        jdbc.update(
                "insert into favorites (id, user_id, listing_id) values (?, ?, ?)",
                UUID.randomUUID(),
                other.getId(),
                unrelated.getId());

        // Personal listing cleanup precedes user deletion; creator references on managed stores are
        // retained until SET NULL.
        jdbc.update("delete from listings where user_id = ? and store_id is null", testUser.getId());
        assertThat(jdbc.update("delete from users where id = ?", testUser.getId()))
                .isEqualTo(1);

        assertThat(userRepository.existsById(testUser.getId())).isFalse();
        assertThat(listingRepository.existsById(owned.getId())).isFalse();
        assertThat(listingRepository.existsById(secondOwned.getId())).isFalse();
        assertThat(listingRepository.existsById(unrelated.getId())).isTrue();
        assertThat(userRepository.existsById(other.getId())).isTrue();
        for (String table : new String[] {
            "listing_asset_keys",
            "listing_sizes",
            "listing_cities",
            "listing_colors",
            "listing_contact_types",
            "favorites",
            "offers",
            "chats"
        }) {
            assertThat(jdbc.queryForObject(
                            "select count(*) from " + table + " where listing_id = ?", Integer.class, owned.getId()))
                    .as(table)
                    .isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from messages", Integer.class))
                .isZero();
        assertThat(countForUser("favorites", other.getId())).isEqualTo(1);
        assertThat(countForUser("pins", other.getId())).isEqualTo(1);
        assertThat(cityRepository.existsById(testCity.getId())).isTrue();
        verifyNoInteractions(cognitoClient, assets);
    }

    @Test
    void deletingStoreOwnerCleansPersonalAndStoreListingAssetsSeparately() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        Store shop = stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(testUser)
                .slug("delete-owner-shop")
                .shopName("Shop")
                .description("Shop details")
                .phone("0600000000")
                .build());
        Listing personal = createTestListing("Personal item", testUser, testCity, testCategory);
        Listing shopItem = createTestListing("Shop item", testUser, testCity, testCategory);
        shopItem.setUser(null);
        shopItem.setStore(shop);
        listingRepository.saveAndFlush(shopItem);
        User other = otherUser("unrelated-shop-owner@example.com");
        Listing unrelated = createTestListing("Unrelated item", other, testCity, testCategory);
        jdbc.update(
                "insert into permissions (id, user_id, resource_type, resource_id, permission_type,"
                        + " created_at) values (?, ?, 'STORE', ?, 'MANAGER', CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                other.getId(),
                shop.getId());

        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());

        assertThat(stores.existsById(shop.getId())).isFalse();
        assertThat(jdbc.queryForObject(
                        "select count(*) from permissions where resource_type = 'STORE' and" + " resource_id = ?",
                        Long.class,
                        shop.getId()))
                .isZero();
        assertThat(listingRepository.existsById(personal.getId())).isFalse();
        assertThat(listingRepository.existsById(shopItem.getId())).isFalse();
        assertThat(listingRepository.existsById(unrelated.getId())).isTrue();
        verify(assets).deleteUserAssets(testUser.getId());
        verify(assets).deleteListingAssets(personal.getId());
        verify(assets).deleteListingAssets(shopItem.getId());
        verifyNoMoreInteractions(assets);
    }

    @Test
    void failedOwnerDeletionRestoresStoreListingsAndTeamPermissions() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        User manager = otherUser("rollback-manager@example.com");
        Store shop = stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(testUser)
                .slug("rollback-store")
                .shopName("Rollback store")
                .build());
        Listing item = createTestListing("Manager-created item", manager, testCity, testCategory);
        item.setStore(shop);
        listingRepository.saveAndFlush(item);
        jdbc.update(
                "insert into permissions"
                        + " (id,user_id,resource_type,resource_id,permission_type,created_at) values"
                        + " (?,?,'STORE',?,'OWNER',CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                testUser.getId(),
                shop.getId());
        jdbc.update(
                "insert into permissions"
                        + " (id,user_id,resource_type,resource_id,permission_type,created_at) values"
                        + " (?,?,'STORE',?,'MANAGER',CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                manager.getId(),
                shop.getId());
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(CognitoIdentityProviderException.builder()
                        .statusCode(503)
                        .message("Unavailable")
                        .build());

        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isServiceUnavailable());

        assertThat(userRepository.existsById(testUser.getId())).isTrue();
        assertThat(stores.existsById(shop.getId())).isTrue();
        assertThat(listingRepository.existsById(item.getId())).isTrue();
        assertThat(jdbc.queryForObject(
                        "select count(*) from permissions where resource_type='STORE' and" + " resource_id=?",
                        Long.class,
                        shop.getId()))
                .isEqualTo(2);
        mockMvc.perform(get("/api/account/stores/current")
                        .with(authenticatedUser(manager))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk());
        verifyNoInteractions(assets);
    }

    @Test
    void deletingAManagerCleansOnlyPersonalAssetsAndPreservesManagedStoreListings() throws Exception {
        User owner = otherUser("retained-store-owner@example.com");
        Store shop = stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(owner)
                .slug("retained-store")
                .shopName("Retained store")
                .build());
        Listing personal = createTestListing("Personal item", testUser, testCity, testCategory);
        Listing shopItem = createTestListing("Store item", testUser, testCity, testCategory);
        shopItem.setStore(shop);
        listingRepository.saveAndFlush(shopItem);
        jdbc.update(
                "insert into permissions"
                        + " (id,user_id,resource_type,resource_id,permission_type,created_at) values"
                        + " (?,?,'STORE',?,'MANAGER',CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                testUser.getId(),
                shop.getId());

        mockMvc.perform(delete("/api/profile").with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());

        assertThat(userRepository.existsById(testUser.getId())).isFalse();
        assertThat(listingRepository.existsById(personal.getId())).isFalse();
        assertThat(stores.existsById(shop.getId())).isTrue();
        assertThat(listingRepository.existsById(shopItem.getId())).isTrue();
        assertThat(jdbc.queryForObject("select user_id from listings where id=?", UUID.class, shopItem.getId()))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "select count(*) from permissions where user_id=?", Long.class, testUser.getId()))
                .isZero();
        verify(assets).deleteUserAssets(testUser.getId());
        verify(assets).deleteListingAssets(personal.getId());
        verifyNoMoreInteractions(assets);
    }

    private User otherUser(String email) {
        return userRepository.save(User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .id(UUID.randomUUID())
                .email(email)
                .firstName("Other")
                .lastName("User")
                .build());
    }

    private void addAccountData(User user, Listing favorite) {
        jdbc.update(
                "insert into user_preferences (id, user_id, category_id) values (?, ?, ?)",
                UUID.randomUUID(),
                user.getId(),
                testCategory.getId());
        jdbc.update(
                "insert into favorites (id, user_id, listing_id) values (?, ?, ?)",
                UUID.randomUUID(),
                user.getId(),
                favorite.getId());
        jdbc.update(
                "insert into pins (id, user_id, purpose, pin_hash, created_at, expires_at,"
                        + " attempts) values (?, ?, 'PASSWORD_RESET', 'hash', CURRENT_TIMESTAMP,"
                        + " CURRENT_TIMESTAMP, 0)",
                UUID.randomUUID(),
                user.getId());
        jdbc.update(
                "insert into notifications (id, user_id, type, payload) values (?, ?, 'TEST'," + " '{}')",
                UUID.randomUUID(),
                user.getId());
    }

    private UUID addConversation(User buyer, Listing listing) {
        UUID offer = UUID.randomUUID();
        UUID chat = UUID.randomUUID();
        jdbc.update(
                "insert into offers (id, user_id, listing_id, price, delivery_types, message,"
                        + " status) values (?, ?, ?, 50, ARRAY['MEETUP'], 'Offer', 'ACCEPTED')",
                offer,
                buyer.getId(),
                listing.getId());
        jdbc.update(
                "insert into chats (id, offer_id, listing_id, owner_id, buyer_id) values (?, ?, ?," + " ?, ?)",
                chat,
                offer,
                listing.getId(),
                listing.getUser().getId(),
                buyer.getId());
        jdbc.update(
                "insert into messages (id, chat_id, sender_id, content, is_system) values (?, ?, ?,"
                        + " 'Hello', FALSE)",
                UUID.randomUUID(),
                chat,
                buyer.getId());
        return chat;
    }

    private int countForUser(String table, UUID userId) {
        return jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, userId);
    }
}
