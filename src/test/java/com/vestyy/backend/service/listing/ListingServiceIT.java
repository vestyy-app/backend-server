package com.vestyy.backend.service.listing;

import static org.junit.jupiter.api.Assertions.*;

import com.vestio.common.entity.Notification;
import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.service.common.AbstractServiceIT;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Transactional
public class ListingServiceIT extends AbstractServiceIT {

    @Autowired
    private ListingService listingService;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private EntityManager entityManager;

    static Stream<Arguments> invalidColorValues() {
        return Stream.of(
                        List.of("Noir", "Noir"),
                        List.of("Noir", " noir "),
                        List.of("Noir", "Black"),
                        List.of("Gray", "Grey", "Gris"),
                        List.of("أزرق", "Bleu"),
                        List.of("Neon Green", "NEON  GREEN"),
                        List.of("Neon Green", "neon\u00a0green"),
                        List.of("Bleu", "Ｂｌｅｕ"),
                        List.of("أحمر", "ا\u0654حمر"),
                        List.of("Ultraviolet"),
                        List.of("Blue", "not-a-color"),
                        List.of("Bleu marine"),
                        Arrays.asList("Noir", null),
                        List.of("\u00a0"),
                        List.of(""))
                .map(colors -> Arguments.of(colors));
    }

    static Stream<Arguments> optionalColorValues() {
        return Stream.<List<String>>of(null, List.of()).map(colors -> Arguments.of(colors));
    }

    @ParameterizedTest
    @MethodSource("invalidColorValues")
    void createRejectsInvalidColorsWithoutPersistingAListingOrNotification(List<String> colors) {
        long listingsBefore = listingRepository.count();
        long notificationsBefore = notificationRepository.count();

        BadRequestException error =
                assertThrows(BadRequestException.class, () -> listingService.createListing(listingWithColors(colors)));

        assertEquals(ApiErrorCode.ERR_INVALID_LISTING_COLORS, error.getErrorCode());
        assertEquals(listingsBefore, listingRepository.count());
        assertEquals(notificationsBefore, notificationRepository.count());
    }

    @ParameterizedTest
    @MethodSource("invalidColorValues")
    void updateRejectsInvalidColorsWithoutChangingTheListing(List<String> colors) {
        Listing original = createTestListing("Original", testUser, testCity, testCategory);
        UUID id = original.getId();
        listingRepository.flush();
        long notificationsBefore = notificationRepository.count();

        BadRequestException error = assertThrows(
                BadRequestException.class, () -> listingService.updateListing(id, listingWithColors(colors)));

        assertEquals(ApiErrorCode.ERR_INVALID_LISTING_COLORS, error.getErrorCode());
        listingRepository.flush();
        entityManager.clear();
        Listing unchanged = listingRepository.findById(id).orElseThrow();
        assertEquals("Original", unchanged.getTitle());
        assertEquals(new BigDecimal("100.00"), unchanged.getPrice());
        assertEquals(List.of("Black"), unchanged.getColors());
        assertEquals(notificationsBefore, notificationRepository.count());
    }

    @ParameterizedTest
    @MethodSource("optionalColorValues")
    void createAndUpdateAllowOmittedOrEmptyColors(List<String> colors) {
        ListingDto created = listingService.createListing(listingWithColors(colors));
        listingRepository.flush();
        entityManager.clear();
        assertTrue(listingRepository
                .findById(created.getId())
                .orElseThrow()
                .getColors()
                .isEmpty());

        listingService.updateListing(created.getId(), listingWithColors(List.of("Blue")));
        listingService.updateListing(created.getId(), listingWithColors(colors));
        listingRepository.flush();
        entityManager.clear();
        assertTrue(listingRepository
                .findById(created.getId())
                .orElseThrow()
                .getColors()
                .isEmpty());
    }

    @Test
    void createAndUpdatePersistOnlyCanonicalColorNames() {
        ListingDto created = listingService.createListing(listingWithColors(List.of(" noir ", "BLEU", "أخضر فاقع")));
        assertEquals(List.of("Black", "Blue", "Neon Green"), created.getColors());
        listingRepository.flush();
        entityManager.clear();
        assertEquals(
                List.of("Black", "Blue", "Neon Green"),
                listingRepository.findById(created.getId()).orElseThrow().getColors());

        ListingDto updated =
                listingService.updateListing(created.getId(), listingWithColors(List.of("Gris", "Vert fluo")));
        assertEquals(List.of("Gray", "Neon Green"), updated.getColors());
        listingRepository.flush();
        entityManager.clear();
        assertEquals(
                List.of("Gray", "Neon Green"),
                listingRepository.findById(created.getId()).orElseThrow().getColors());
    }

    @Test
    void differentListingsMayPersistTheSameColor() {
        ListingDto first = listingService.createListing(listingWithColors(List.of("Noir")));
        ListingDto second = listingService.createListing(listingWithColors(List.of("Noir")));
        assertNotEquals(first.getId(), second.getId());
        listingRepository.flush();
        entityManager.clear();
        for (UUID id : List.of(first.getId(), second.getId())) {
            assertEquals(
                    List.of("Black"),
                    listingRepository.findById(id).orElseThrow().getColors());
        }
    }

    private ListingDto listingWithColors(List<String> colors) {
        return ListingDto.builder()
                .title("Validated colors")
                .price(BigDecimal.TEN)
                .quantity(1)
                .condition(Condition.GOOD)
                .contactTypes(List.of(ContactType.MEETUP))
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .colors(colors)
                .build();
    }

    @Test
    public void createListingShouldPersistListing() {
        UUID suppliedId = UUID.randomUUID();
        ListingDto dto = ListingDto.builder()
                .id(suppliedId)
                .title("Cool T-shirt")
                .price(new BigDecimal("19.99"))
                .quantity(1)
                .contactTypes(List.of(ContactType.MEETUP))
                .condition(Condition.NEW_WITH_TAGS)
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .colors(List.of("Blue", "White"))
                .build();

        ListingDto created = listingService.createListing(dto);

        assertNotNull(created.getId());
        assertNotEquals(suppliedId, created.getId());
        assertEquals("Cool T-shirt", created.getTitle());
        assertEquals(ListingStatus.AWAITING_ASSETS, created.getStatus());
        assertEquals(testUser.getId(), created.getUserId());
        assertTrue(created.getCityIds().contains(testCity.getId()));
        notificationRepository.flush();
        List<Notification> notifications = notificationRepository.findAll();
        assertEquals(1, notifications.size());
        Notification notification = notifications.getFirst();
        assertNotNull(notification.getId());
        assertEquals(NotificationType.LISTING_CREATED, notification.getType());
        assertEquals(testUser.getId(), notification.getUserId());
        assertEquals(created.getId(), notification.getListingId());
    }

    @Test
    public void createListingWithSizeShouldPersistSize() {
        ListingDto dto = ListingDto.builder()
                .title("T-shirt with size")
                .price(new BigDecimal("25.00"))
                .quantity(1)
                .contactTypes(List.of(ContactType.DELIVERY))
                .condition(Condition.NEW_WITH_TAGS)
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .sizeIds(List.of(testSize.getId()))
                .build();

        ListingDto created = listingService.createListing(dto);

        assertTrue(created.getSizeIds().contains(testSize.getId()));
    }

    @Test
    public void updateListingShouldModifyExistingListing() {
        ListingDto createDto = ListingDto.builder()
                .title("Original Title")
                .price(new BigDecimal("10.00"))
                .quantity(1)
                .contactTypes(List.of(ContactType.DELIVERY))
                .condition(Condition.GOOD)
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .build();
        ListingDto created = listingService.createListing(createDto);

        ListingDto updateDto = ListingDto.builder()
                .title("Updated Title")
                .price(new BigDecimal("15.00"))
                .quantity(2)
                .contactTypes(List.of(ContactType.PARCEL))
                .condition(Condition.VERY_GOOD)
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .build();

        ListingDto updated = listingService.updateListing(created.getId(), updateDto);

        assertEquals("Updated Title", updated.getTitle());
        assertEquals(new BigDecimal("15.00"), updated.getPrice());
        assertEquals(ListingStatus.AWAITING_ASSETS, updated.getStatus());
    }

    @Test
    void updatesListingCategoryAndReplacesAssociatedSizes() {
        Listing listing = createTestListing("Original", testUser, testCity, testCategory);
        Category replacement = categoryRepository.save(Category.builder()
                .id(UUID.randomUUID())
                .code("replacement")
                .slug("replacement")
                .sizeGroup(testSizeGroup)
                .build());
        ListingDto changes = ListingDto.builder()
                .title("Updated")
                .price(new BigDecimal("12.00"))
                .quantity(1)
                .condition(Condition.GOOD)
                .contactTypes(List.of(ContactType.MEETUP))
                .cityIds(List.of())
                .categoryId(replacement.getId())
                .sizeIds(List.of(testSize.getId()))
                .build();

        ListingDto updated = listingService.updateListing(listing.getId(), changes);

        assertEquals(replacement.getId(), updated.getCategoryId());
        assertEquals("replacement", updated.getCategoryCode());
        assertEquals("replacement", updated.getCategorySlug());
        assertEquals(List.of(testSize.getId()), updated.getSizeIds());
        assertTrue(updated.getCityIds().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "city, One or more cities not found",
        "size, One or more sizes not found",
        "category, Category not found"
    })
    void rejectsUnknownCatalogReferencesOnCreateAndUpdate(String reference, String expectedMessage) {
        Listing listing = createTestListing("Original", testUser, testCity, testCategory);
        UUID unknown = UUID.randomUUID();
        String missingMessage = "category".equals(reference) ? expectedMessage + ": " + unknown : expectedMessage;
        ListingDto dto = ListingDto.builder()
                .title(listing.getTitle())
                .price(listing.getPrice())
                .quantity(listing.getQuantity())
                .condition(listing.getCondition())
                .contactTypes(listing.getContactTypes())
                .categoryId("category".equals(reference) ? unknown : testCategory.getId())
                .cityIds("city".equals(reference) ? List.of(unknown) : List.of(testCity.getId()))
                .sizeIds("size".equals(reference) ? List.of(unknown) : List.of(testSize.getId()))
                .build();

        assertEquals(
                missingMessage,
                assertThrows(ResourceNotFoundException.class, () -> listingService.createListing(dto))
                        .getMessage());
        assertEquals(
                missingMessage,
                assertThrows(ResourceNotFoundException.class, () -> listingService.updateListing(listing.getId(), dto))
                        .getMessage());
    }

    @Test
    public void deleteListingShouldRemoveFromDb() {
        ListingDto dto = ListingDto.builder()
                .title("To be deleted")
                .price(new BigDecimal("5.00"))
                .quantity(1)
                .contactTypes(List.of(ContactType.MEETUP))
                .condition(Condition.SATISFACTORY)
                .cityIds(List.of(testCity.getId()))
                .categoryId(testCategory.getId())
                .build();
        ListingDto created = listingService.createListing(dto);

        listingService.deleteListing(created.getId());

        assertThrows(ResourceNotFoundException.class, () -> listingService.getListing(created.getId()));
    }

    @Test
    public void getListingWithNonExistentIdShouldThrowException() {
        assertThrows(ResourceNotFoundException.class, () -> listingService.getListing(UUID.randomUUID()));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void getPendingListingsShouldFilterByCurrentUserAndStatusAndMapListingDetails() {
        Listing pending = createPendingListing("My pending listing", testUser);
        User otherUser = createTestUser("other@example.com");
        Listing otherPending = createPendingListing("Other pending listing", otherUser);
        createTestListing("My available listing", testUser, testCity, testCategory);

        List<ListingSummaryDto> listings =
                listingService.getPendingListingsForUser(12, 0).items();

        assertEquals(1, listings.size());
        ListingSummaryDto result = listings.getFirst();
        assertEquals(pending.getId(), result.getId());
        assertEquals(testUser.getId(), result.getUserId());
        assertEquals(ListingStatus.PENDING, result.getStatus());
        assertEquals(List.of(testCity.getName()), result.getCityNames());
        assertEquals(List.of(testSize.getName()), result.getSizeNames());

        setupSecurityContext(otherUser);
        assertEquals(
                List.of(otherPending.getId()),
                listingService.getPendingListingsForUser(12, 0).items().stream()
                        .map(ListingSummaryDto::getId)
                        .toList());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void getPendingListingsShouldReturnNewestFirstAcrossPages() {
        assertTrue(listingService.getPendingListingsForUser(1, 0).items().isEmpty());
        Listing older = createPendingListing("Older pending listing", testUser);
        Listing newer = createPendingListing("Newer pending listing", testUser);

        assertEquals(
                List.of(newer.getId()),
                listingService.getPendingListingsForUser(1, 0).items().stream()
                        .map(ListingSummaryDto::getId)
                        .toList());
        assertEquals(
                List.of(older.getId()),
                listingService.getPendingListingsForUser(1, 1).items().stream()
                        .map(ListingSummaryDto::getId)
                        .toList());
        assertTrue(listingService.getPendingListingsForUser(1, 2).items().isEmpty());
    }

    private Listing createPendingListing(String title, User owner) {
        Listing listing = createTestListing(title, owner, testCity, testCategory);
        listing.setStatus(ListingStatus.PENDING);
        listing.setSizes(new LinkedHashSet<>(List.of(testSize)));
        return listingRepository.save(listing);
    }

    @Test
    public void updateListingByNonOwnerShouldThrowException() {
        // Given
        Listing listing = createTestListing("Other's Listing", testUser, testCity, testCategory);

        // Switch user
        setupSecurityContext(createTestUser("other@example.com"));

        ListingDto updateDto = ListingDto.builder().title("Try to update").build();

        // When & Then
        assertThrows(ResponseStatusException.class, () -> listingService.updateListing(listing.getId(), updateDto));
    }

    @Test
    public void deleteListingByNonOwnerShouldThrowException() {
        // Given
        Listing listing = createTestListing("Other's Listing", testUser, testCity, testCategory);

        // Switch user
        setupSecurityContext(createTestUser("other@example.com"));

        // When & Then
        assertThrows(ResponseStatusException.class, () -> listingService.deleteListing(listing.getId()));
    }
}
