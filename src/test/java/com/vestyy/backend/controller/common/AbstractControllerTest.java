package com.vestyy.backend.controller.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.publisher.AppSyncEventsPublisher;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.catalog.Size;
import com.vestyy.backend.entity.catalog.SizeGroup;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.catalog.CategoryRepository;
import com.vestyy.backend.repository.catalog.CityRepository;
import com.vestyy.backend.repository.catalog.SizeGroupRepository;
import com.vestyy.backend.repository.catalog.SizeRepository;
import com.vestyy.backend.repository.listing.ListingRepository;
import com.vestyy.backend.repository.user.UserPreferenceRepository;
import com.vestyy.backend.repository.user.UserRepository;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractControllerTest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    private CacheManager catalogCaches;

    @Autowired
    protected UserRepository userRepository;

    @Autowired
    protected UserPreferenceRepository userPreferenceRepository;

    @Autowired
    protected ListingRepository listingRepository;

    @Autowired
    protected CityRepository cityRepository;

    @Autowired
    protected CategoryRepository categoryRepository;

    @Autowired
    protected SizeRepository sizeRepository;

    @Autowired
    protected SizeGroupRepository sizeGroupRepository;

    @MockitoBean
    protected CognitoIdentityProviderClient cognitoClient;

    @MockitoBean
    protected AppSyncEventsPublisher publisher;

    protected final String TEST_EMAIL = "test@example.com";

    protected User testUser;
    protected City testCity;
    protected Category testCategory;
    protected Size testSize;
    protected SizeGroup testSizeGroup;

    /** Exercises invitation acceptance before using established-member permissions in domain tests. */
    protected void acceptStoreInvitation(User recipient, UUID storeId) throws Exception {
        recipient.setEmailVerified(true);
        userRepository.saveAndFlush(recipient);
        String response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/account/store-invitations")
                        .with(authenticatedUser(recipient)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        for (JsonNode invitation : objectMapper.readTree(response)) {
            if (storeId.toString().equals(invitation.get("storeId").asString())) {
                mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                        "/api/account/store-invitations/{id}/response",
                                        invitation.get("id").asString())
                                .with(authenticatedUser(recipient))
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"ACCEPTED\"}"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isOk());
                return;
            }
        }
        throw new AssertionError("Pending invitation not found");
    }

    protected void assignAcceptedStoreMember(UUID storeId, User recipient, String role) throws Exception {
        String members = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/account/stores/{id}/members", storeId)
                        .with(authenticatedUser(testUser)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        for (JsonNode member : objectMapper.readTree(members)) {
            if (recipient.getId().toString().equals(member.get("userId").asString())) {
                mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                        "/api/account/stores/{id}/members/{userId}", storeId, recipient.getId())
                                .with(authenticatedUser(testUser))
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content("{\"type\":\"" + role + "\"}"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isOk());
                return;
            }
        }
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/account/stores/{id}/invitations", storeId)
                        .with(authenticatedUser(testUser))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of("email", recipient.getEmail(), "type", role))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status")
                        .value("PENDING"));
        acceptStoreInvitation(recipient, storeId);
    }

    @BeforeEach
    public void setup() {
        catalogCaches.getCache("categories").clear();
        catalogCaches.getCache("categoryDescendants").clear();
        catalogCaches.getCache("cities").clear();
        catalogCaches.getCache("sizes").clear();
        when(publisher.dispatchNotificationEvent(any())).thenReturn(CompletableFuture.completedFuture(null));
        when(publisher.dispatchEvent(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        listingRepository.deleteAll();
        userPreferenceRepository.deleteAll();
        userRepository.deleteAll();
        // Flush referencing-row removals before deleting the category hierarchy in one statement.
        categoryRepository.flush();
        categoryRepository.deleteAllInBatch();
        cityRepository.deleteAll();
        sizeRepository.deleteAll();
        sizeGroupRepository.deleteAll();

        initializeDefaultData();
    }

    private void initializeDefaultData() {
        testUser = User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .id(UUID.randomUUID())
                .email(TEST_EMAIL)
                .firstName("Test")
                .lastName("User")
                .build();
        userRepository.save(testUser);

        testCity = City.builder()
                .id(UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))
                .name("Casablanca")
                .build();
        cityRepository.save(testCity);

        testSizeGroup =
                SizeGroup.builder().id(UUID.randomUUID()).name("Clothing").build();
        sizeGroupRepository.save(testSizeGroup);

        testSize = Size.builder()
                .id(UUID.randomUUID())
                .name("M")
                .sizeGroup(testSizeGroup)
                .build();
        sizeRepository.save(testSize);

        testCategory = Category.builder()
                .id(UUID.fromString("660e8400-e29b-41d4-a716-446655440000"))
                .code("tops")
                .slug("tops")
                .sizeGroup(testSizeGroup)
                .build();
        categoryRepository.save(testCategory);
    }

    protected Listing createTestListing(String title, User user, City city, Category category) {
        Listing listing = Listing.builder()
                .id(UUID.randomUUID())
                .title(title)
                .description("Default description")
                .price(new BigDecimal("100.00"))
                .quantity(1)
                .condition(Condition.GOOD)
                .contactTypes(List.of(ContactType.MEETUP))
                .status(ListingStatus.AVAILABLE)
                .user(user)
                .cities(new LinkedHashSet<>(List.of(city)))
                .category(category)
                .colors(List.of("Black"))
                .build();
        return listingRepository.save(listing);
    }

    @AfterEach
    public void cleanUp() {
        catalogCaches.getCache("categories").clear();
        catalogCaches.getCache("categoryDescendants").clear();
        catalogCaches.getCache("cities").clear();
        catalogCaches.getCache("sizes").clear();
        listingRepository.deleteAll();
        userPreferenceRepository.deleteAll();
        userRepository.deleteAll();
        // Flush referencing-row removals before deleting the category hierarchy in one statement.
        categoryRepository.flush();
        categoryRepository.deleteAllInBatch();
        cityRepository.deleteAll();
        sizeRepository.deleteAll();
        sizeGroupRepository.deleteAll();
    }

    protected RequestPostProcessor authenticatedUser(User user) {
        return SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(jwt -> jwt.subject(user.getId().toString())
                        .claim("username", user.getId().toString()));
    }
}
