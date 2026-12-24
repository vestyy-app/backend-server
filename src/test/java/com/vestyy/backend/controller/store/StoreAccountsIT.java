package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

class StoreAccountsIT extends AbstractControllerTest {
    @Autowired
    StoreRepository stores;

    @Autowired
    JdbcTemplate jdbc;

    private void pro() {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
    }

    private Store store() {
        pro();
        return stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(testUser)
                .slug("shop-" + UUID.randomUUID())
                .shopName("Atelier Nora")
                .description("Vintage shop")
                .phone("+212600000000")
                .includeLocation(true)
                .city("Casablanca")
                .address("12 Rue du Parc")
                .build());
    }

    private String requestBody() {
        return """
        {"shopName":"Atelier Nora","description":"Vintage shop","phone":"+212600000000",
         "includeLocation":true,"city":"Casablanca","address":"12 Rue du Parc",
         "includeOpeningHours":true,"openingHours":{"monday":{"enabled":true,"opensAt":"09:00","closesAt":"18:00"}},
         "instagram":"https://instagram.com/atelier-nora"}
        """;
    }

    @Test
    void profileSlugsDoNotCollideWithStoreCreationOrInvitations() throws Exception {
        pro();
        for (String name : List.of("New", "Invitations")) {
            String slug = name.toLowerCase(java.util.Locale.ROOT) + "-store";
            mockMvc.perform(post("/api/account/stores")
                            .with(authenticatedUser(testUser))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(requestBody().replace("Atelier Nora", name)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.slug").value(slug));
            mockMvc.perform(get("/api/stores/{slug}", slug)).andExpect(status().isOk());
        }
    }

    @Test
    void proCanCreateMultipleStoresWithSeparateOwnerGrants() throws Exception {
        mockMvc.perform(post("/api/pro/stores")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/pro/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody()))
                .andExpect(status().isForbidden());
        pro();
        String body = mockMvc.perform(post("/api/pro/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shopName").value("Atelier Nora"))
                .andExpect(jsonPath("$.openingHours.monday.opensAt").value("09:00:00"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String slug = objectMapper.readTree(body).get("slug").asText();
        mockMvc.perform(get("/api/stores/{slug}", slug)).andExpect(status().isOk());
        mockMvc.perform(post("/api/pro/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value(slug + "-2"));
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty());
        assertThat(stores.findAllByOwnerId(testUser.getId())).hasSize(2);
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM permissions WHERE user_id = ? AND" + " permission_type = 'OWNER'",
                        Long.class,
                        testUser.getId()))
                .isEqualTo(2);
    }

    @Test
    void storeHeaderRequiresCurrentAccessRegardlessOfProStatus() throws Exception {
        Store shop = store();
        mockMvc.perform(get("/api/pro/stores/current").header("X-Store-Id", shop.getId()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/pro/stores/current").with(authenticatedUser(testUser)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/pro/stores/current")
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(shop.getId().toString()));
        for (String invalid :
                List.of("", "invalid", "1-1-1-1-1", UUID.randomUUID().toString())) {
            mockMvc.perform(get("/api/pro/stores/current")
                            .with(authenticatedUser(testUser))
                            .header("X-Store-Id", invalid))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/pro/stores/current")
                        .with(authenticatedUser(testUser))
                        .header(
                                "X-Store-Id",
                                shop.getId().toString(),
                                shop.getId().toString()))
                .andExpect(status().isForbidden());
        testUser.setAccountType(AccountType.REGULAR);
        userRepository.saveAndFlush(testUser);
        mockMvc.perform(get("/api/pro/stores/current")
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk());
        // Shared authenticated endpoints must also reject forged store selection.
        mockMvc.perform(get("/api/offers/received")
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk());
    }

    @Test
    void listingProjectionsExposeStoreIdentityAndRequireAPublisher() throws Exception {
        Store shop = store();
        String picture = testUser.getId() + "/stores/" + shop.getId() + "/profile/" + UUID.randomUUID() + ".png";
        shop.setProfileImageKey(picture);
        shop = stores.saveAndFlush(shop);
        Listing listing = createTestListing("Store item", testUser, testCity, testCategory);
        listing.setStore(shop);
        listing = listingRepository.saveAndFlush(listing);
        mockMvc.perform(get("/api/listings/{id}", listing.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.storeId").value(shop.getId().toString()))
                .andExpect(jsonPath("$.sellerName").value("Atelier Nora"))
                .andExpect(jsonPath("$.sellerJoinedDate").isNotEmpty())
                .andExpect(jsonPath("$.sellerLocation").value("12 Rue du Parc"))
                .andExpect(jsonPath("$.seller.accountType").value("PRO"))
                .andExpect(jsonPath("$.seller.profileImageKey").value(picture))
                .andExpect(jsonPath("$.seller.location").value("12 Rue du Parc"));
        mockMvc.perform(get("/api/listings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sellerName").value("Atelier Nora"))
                .andExpect(jsonPath("$.items[0].storeId").value(shop.getId().toString()))
                .andExpect(jsonPath("$.items[0].sellerLocation").value("12 Rue du Parc"))
                .andExpect(jsonPath("$.items[0].seller.profileImageKey").value(picture));
        Listing another = createTestListing("Another store item", testUser, testCity, testCategory);
        another.setStore(shop);
        listingRepository.saveAndFlush(another);
        createTestListing("Owner personal item", testUser, testCity, testCategory);
        mockMvc.perform(get("/api/listings/{id}/publisher-listings", listing.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].sellerName").value("Atelier Nora"));
        mockMvc.perform(get("/api/stores/{slug}/listings", shop.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
        UUID listingId = listing.getId();
        assertThat(jdbc.update("update listings set user_id = ? where id = ?", testUser.getId(), listingId))
                .isEqualTo(1);
        assertThatThrownBy(() ->
                        jdbc.update("update listings set user_id = null, store_id = null where id = ?", listingId))
                .isInstanceOf(DataIntegrityViolationException.class);
        mockMvc.perform(delete("/api/listings/{id}", listingId).with(authenticatedUser(testUser)))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/listings/{id}", listingId)
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isNoContent());
    }

    @Test
    void userAndStoreLookupsNeverMixPublishingIdentities() throws Exception {
        Store shop = store();
        Listing personal = createTestListing("Owner personal item", testUser, testCity, testCategory);
        Listing shopItem = createTestListing("Shop item", testUser, testCity, testCategory);
        shopItem.setStore(shop);
        listingRepository.saveAndFlush(shopItem);
        assertThat(listingRepository.findIdsByUserId(testUser.getId())).containsExactly(personal.getId());
        assertThat(listingRepository.findIdsByStoreId(shop.getId())).containsExactly(shopItem.getId());
        assertThat(listingRepository.findIdsByStoreId(UUID.randomUUID())).isEmpty();
        mockMvc.perform(get("/api/listings/{id}/publisher-listings", personal.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/listings/{id}/publisher-listings", shopItem.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/stores/{slug}/listings", shop.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(shopItem.getId().toString()))
                .andExpect(jsonPath("$.items[0].descriptionPreview").doesNotExist());

        personal.setStatus(ListingStatus.PENDING);
        listingRepository.saveAndFlush(personal);
        shopItem.setStatus(ListingStatus.PENDING);
        listingRepository.saveAndFlush(shopItem);
        mockMvc.perform(get("/api/listings/pending")
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(shopItem.getId().toString()));
    }

    @Test
    void optedOutStoreLocationIsNeverExposed() throws Exception {
        Store shop = store();
        shop.setIncludeLocation(false);
        stores.saveAndFlush(shop);
        Listing listing = createTestListing("No public address", testUser, testCity, testCategory);
        listing.setStore(shop);
        listingRepository.saveAndFlush(listing);
        mockMvc.perform(get("/api/listings/{id}", listing.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sellerLocation").doesNotExist())
                .andExpect(jsonPath("$.seller.location").doesNotExist());
        mockMvc.perform(get("/api/stores/{slug}/listings", shop.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sellerLocation").doesNotExist())
                .andExpect(jsonPath("$.items[0].seller.location").doesNotExist());
    }

    @Test
    void createListingUsesHeaderOwnerAndIgnoresForgedOwnerIds() throws Exception {
        Store shop = store();
        ListingDto request = ListingDto.builder()
                .title("Created by store")
                .description("Store listing")
                .price(new BigDecimal("100"))
                .condition(Condition.GOOD)
                .quantity(1)
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .contactTypes(List.of(ContactType.MEETUP))
                .userId(UUID.randomUUID())
                .storeId(UUID.randomUUID())
                .build();
        mockMvc.perform(post("/api/listings")
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storeId").value(shop.getId().toString()))
                .andExpect(jsonPath("$.userId").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.status").value("AWAITING_ASSETS"));
        assertThat(listingRepository.findIdsByUserId(testUser.getId())).isEmpty();
        List<UUID> shopListingIds = listingRepository.findIdsByStoreId(shop.getId());
        assertThat(shopListingIds).hasSize(1);
        Listing shopListing =
                listingRepository.findById(shopListingIds.getFirst()).orElseThrow();
        assertThat(shopListing.getUser().getId()).isEqualTo(testUser.getId());
        assertThat(shopListing.getStore().getId()).isEqualTo(shop.getId());

        mockMvc.perform(post("/api/listings")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(testUser.getId().toString()));
        assertThat(listingRepository.findIdsByUserId(testUser.getId())).hasSize(1);
        assertThat(listingRepository.findIdsByStoreId(shop.getId())).containsExactlyElementsOf(shopListingIds);

        testUser.setAccountType(AccountType.REGULAR);
        userRepository.saveAndFlush(testUser);
        mockMvc.perform(post("/api/listings")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.storeId").doesNotExist());
        List<UUID> userListingIds = listingRepository.findIdsByUserId(testUser.getId());
        assertThat(userListingIds).hasSize(2);
        Listing personalListing =
                listingRepository.findById(userListingIds.getFirst()).orElseThrow();
        assertThat(personalListing.getUser().getId()).isEqualTo(testUser.getId());
        assertThat(personalListing.getStore()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"accept", "refuse"})
    void storeOfferInboxAndDecisionsResolveTheActualOwner(String decision) throws Exception {
        Store shop = store();
        Listing listing = createTestListing("Store offer item", testUser, testCity, testCategory);
        listing.setStore(shop);
        listing = listingRepository.saveAndFlush(listing);
        User buyer = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("buyer-" + UUID.randomUUID())
                .firstName("Buyer")
                .lastName("Pro")
                .email("store-buyer@example.com")
                .emailVerified(true)
                .accountType(AccountType.PRO)
                .build());
        mockMvc.perform(get("/api/pro/stores/current")
                        .with(authenticatedUser(buyer))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/pro/stores").with(authenticatedUser(buyer)).header("X-Store-Id", shop.getId()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/offers/received")
                        .with(authenticatedUser(buyer))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isForbidden());
        Store buyerShop = stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(buyer)
                .slug("buyer-shop")
                .shopName("Buyer shop")
                .description("Buyer shop")
                .phone("+212600000001")
                .build());
        String body = mockMvc.perform(post("/api/listings/{id}/offers", listing.getId())
                        .with(authenticatedUser(buyer))
                        .header("X-Store-Id", buyerShop.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"price\":90,\"deliveryTypes\":[\"MEETUP\"],\"message\":\"Interested\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String offerId = objectMapper.readTree(body).get("id").asText();
        mockMvc.perform(get("/api/offers/received")
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(get("/api/offers/received").with(authenticatedUser(testUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(put("/api/listings/{id}/offers/{offerId}/{decision}", listing.getId(), offerId, decision)
                        .with(authenticatedUser(testUser))
                        .header("X-Store-Id", shop.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(decision.equals("accept") ? "ACCEPTED" : "REFUSED"));
        mockMvc.perform(get("/api/notifications").with(authenticatedUser(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type")
                        .value(decision.equals("accept") ? "offer-accepted" : "offer-refused"))
                .andExpect(jsonPath("$.items[0].payload.offerId").value(offerId))
                .andExpect(jsonPath("$.items[0].payload.ownerName").value(shop.getShopName()));
    }

    @Test
    void regularSellerHasJoinedDateAndNameButNeverLocation() throws Exception {
        createTestListing("Personal item", testUser, testCity, testCategory);
        mockMvc.perform(get("/api/listings"))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.items[0].sellerName").value(testUser.getFirstName() + " " + testUser.getLastName()))
                .andExpect(jsonPath("$.items[0].sellerJoinedDate").isNotEmpty())
                .andExpect(jsonPath("$.items[0].sellerLocation").doesNotExist());
    }
}
