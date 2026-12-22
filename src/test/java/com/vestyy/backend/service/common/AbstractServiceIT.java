package com.vestyy.backend.service.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;

@Slf4j
@SpringBootTest
@ActiveProfiles("test")
public abstract class AbstractServiceIT {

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

    @BeforeEach
    public void setup() {
        catalogCaches.getCache("categories").clear();
        catalogCaches.getCache("categoryDescendants").clear();
        catalogCaches.getCache("cities").clear();
        catalogCaches.getCache("sizes").clear();
        when(publisher.dispatchNotificationEvent(any())).thenReturn(CompletableFuture.completedFuture(null));
        when(publisher.dispatchEvent(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
        SecurityContextHolder.clearContext();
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
        setupSecurityContext(testUser);
    }

    private void initializeDefaultData() {
        testUser = createTestUser(TEST_EMAIL);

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

    protected void setupSecurityContext(User user) {
        setupSecurityContext(user.getId().toString());
    }

    protected void setupSecurityContext(String userId) {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject(userId)
                .claim("username", userId)
                .build();

        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(jwt);
        when(authentication.isAuthenticated()).thenReturn(true);

        SecurityContext securityContext = mock(SecurityContext.class);
        when(securityContext.getAuthentication()).thenReturn(authentication);

        SecurityContextHolder.setContext(securityContext);
    }

    @AfterEach
    public void tearDown() {
        listingRepository.deleteAll();
        userPreferenceRepository.deleteAll();
        userRepository.deleteAll();
        // Flush referencing-row removals before deleting the category hierarchy in one statement.
        categoryRepository.flush();
        categoryRepository.deleteAllInBatch();
        cityRepository.deleteAll();
        sizeRepository.deleteAll();
        sizeGroupRepository.deleteAll();
        SecurityContextHolder.clearContext();
    }

    protected User createTestUser(String email) {
        User user = User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .emailVerified(true)
                .id(UUID.randomUUID())
                .email(email)
                .firstName("Test")
                .lastName("User")
                .build();
        return userRepository.save(user);
    }
}
