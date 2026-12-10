package com.vestyy.backend.controller.common;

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
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractControllerTest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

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
        when(publisher.dispatchNotificationEvent(any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(publisher.dispatchEvent(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        listingRepository.deleteAll();
        userPreferenceRepository.deleteAll();
        userRepository.deleteAll();
        categoryRepository.deleteAll();
        cityRepository.deleteAll();
        sizeRepository.deleteAll();
        sizeGroupRepository.deleteAll();

        initializeDefaultData();
    }

    private void initializeDefaultData() {
        testUser = User.builder().slug("fixture-" + java.util.UUID.randomUUID())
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

        testSizeGroup = SizeGroup.builder()
                .id(UUID.randomUUID())
                .name("Clothing")
                .build();
        sizeGroupRepository.save(testSizeGroup);

        testSize = Size.builder()
                .id(UUID.randomUUID())
                .name("M")
                .sizeGroup(testSizeGroup)
                .build();
        sizeRepository.save(testSize);

        testCategory = Category.builder()
                .id(UUID.fromString("660e8400-e29b-41d4-a716-446655440000"))
                .name("Tops")
                .description("T-shirts, blouses, shirts")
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
        listingRepository.deleteAll();
        userPreferenceRepository.deleteAll();
        userRepository.deleteAll();
        categoryRepository.deleteAll();
        cityRepository.deleteAll();
        sizeRepository.deleteAll();
        sizeGroupRepository.deleteAll();
    }

    protected RequestPostProcessor authenticatedUser(User user) {
        return SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(jwt -> jwt.subject(user.getId().toString()).claim("username", user.getId().toString()));
    }
}
