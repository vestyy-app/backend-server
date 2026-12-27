package com.vestyy.backend.service.listing;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.vestio.common.entity.Notification;
import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.entity.enums.OfferStatus;
import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.dto.offer.CreateOfferRequest;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.listing.Favorite;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.offer.Offer;
import com.vestyy.backend.entity.permission.Permission;
import com.vestyy.backend.entity.permission.PermissionType;
import com.vestyy.backend.entity.permission.ResourceType;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.store.StoreActivity;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.repository.listing.FavoriteRepository;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.repository.offer.OfferRepository;
import com.vestyy.backend.repository.permission.PermissionRepository;
import com.vestyy.backend.repository.store.StoreActivityRepository;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.security.auth.StoreContext;
import com.vestyy.backend.service.asset.AssetService;
import com.vestyy.backend.service.common.AbstractServiceIT;
import com.vestyy.backend.service.offer.OfferService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

@Transactional
public class ListingServiceIT extends AbstractServiceIT {

    @Autowired
    private ListingService listingService;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private FavoriteRepository favoriteRepository;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private OfferService offerService;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private StoreActivityRepository storeActivityRepository;

    @MockitoBean
    private AssetService assetService;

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

    @AfterEach
    void clearSelectedStore() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void markListingSoldTransitionsAndNotifiesOfferRecipientsOnce() {
        Listing listing = createTestListing("Sold jacket", testUser, testCity, testCategory);
        User pendingBuyer = createTestUser("pending-buyer@example.com");
        User acceptedBuyer = createTestUser("accepted-buyer@example.com");
        User refusedBuyer = createTestUser("refused-buyer@example.com");
        User favoriteBuyer = createTestUser("favorite-buyer@example.com");
        User dualBuyer = createTestUser("dual-buyer@example.com");
        createOfferFixture(listing, pendingBuyer, OfferStatus.PENDING);
        createOfferFixture(listing, acceptedBuyer, OfferStatus.ACCEPTED);
        createOfferFixture(listing, refusedBuyer, OfferStatus.REFUSED);
        addFavoriteFixture(listing, favoriteBuyer);
        addFavoriteFixture(listing, dualBuyer);
        createOfferFixture(listing, dualBuyer, OfferStatus.PENDING);
        addFavoriteFixture(listing, testUser);

        ListingDto sold = listingService.markListingSold(listing.getId());

        assertEquals(ListingStatus.SOLD, sold.getStatus());
        assertEquals(
                ListingStatus.SOLD,
                listingRepository.findById(listing.getId()).orElseThrow().getStatus());
        List<Notification> notifications = notificationsForListing(listing.getId());
        assertEquals(3, notifications.size());
        Set<UUID> notifiedUsers =
                notifications.stream().map(Notification::getUserId).collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of(pendingBuyer.getId(), acceptedBuyer.getId(), dualBuyer.getId()), notifiedUsers);
        assertTrue(notifications.stream()
                .noneMatch(notification -> notification.getUserId().equals(favoriteBuyer.getId())));
        for (Notification notification : notifications) {
            assertEquals(NotificationType.LISTING_SOLD, notification.getType());
            assertEquals(listing.getId(), notification.getListingId());
            assertEquals("Sold jacket", notification.getPayload().get("listingTitle"));
        }
        verify(publisher, times(3)).dispatchNotificationEvent(any());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void markListingSoldIsIdempotentWithoutActivityOrNotification() {
        Store store = createStore(testUser, "sold-idempotent");
        Listing listing = createStoreListing(store, testUser, "Idempotent jacket");
        User buyer = createTestUser("idempotent-buyer@example.com");
        createOfferFixture(listing, buyer, OfferStatus.PENDING);
        selectStore(store);

        listingService.markListingSold(listing.getId());
        assertEquals(1, notificationsForListing(listing.getId()).size());
        assertEquals(1, activitiesForStore(store.getId()).size());
        clearInvocations(publisher);

        ListingDto repeated = listingService.markListingSold(listing.getId());

        assertEquals(ListingStatus.SOLD, repeated.getStatus());
        assertEquals(1, notificationsForListing(listing.getId()).size());
        assertEquals(1, activitiesForStore(store.getId()).size());
        verifyNoInteractions(publisher);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void relistTransitionsSoldBackToAvailableWithoutNotificationOrOfferChanges() {
        Listing listing = listingWithStatus("Sold shirt", testUser, ListingStatus.SOLD);
        User buyer = createTestUser("relist-offer-buyer@example.com");
        Offer pending = createOfferFixture(listing, buyer, OfferStatus.PENDING);

        ListingDto relisted = listingService.relistListing(listing.getId());

        assertEquals(ListingStatus.AVAILABLE, relisted.getStatus());
        Listing reloaded = listingRepository.findById(listing.getId()).orElseThrow();
        assertEquals(ListingStatus.AVAILABLE, reloaded.getStatus());
        assertEquals(
                OfferStatus.PENDING,
                offerRepository.findById(pending.getId()).orElseThrow().getStatus());
        assertTrue(notificationsForListing(listing.getId()).isEmpty());
        verifyNoInteractions(publisher);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void relistOfAvailableListingIsIdempotentWithoutActivityOrNotification() {
        Store store = createStore(testUser, "relist-idempotent");
        Listing listing = createTestListing("Available shirt", testUser, testCity, testCategory);
        listing.setStore(store);
        listingRepository.saveAndFlush(listing);
        selectStore(store);

        ListingDto repeated = listingService.relistListing(listing.getId());

        assertEquals(ListingStatus.AVAILABLE, repeated.getStatus());
        assertTrue(activitiesForStore(store.getId()).isEmpty());
        assertTrue(notificationsForListing(listing.getId()).isEmpty());
        verifyNoInteractions(publisher);
    }

    @ParameterizedTest
    @EnumSource(
            value = ListingStatus.class,
            names = {"AWAITING_ASSETS", "PENDING", "REJECTED_CONTENT", "HIDDEN"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void soldAndRelistRejectUnavailableSourceStatuses(ListingStatus status) {
        Listing listing = listingWithStatus("Invalid " + status, testUser, status);

        BadRequestException soldError =
                assertThrows(BadRequestException.class, () -> listingService.markListingSold(listing.getId()));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, soldError.getErrorCode());

        BadRequestException relistError =
                assertThrows(BadRequestException.class, () -> listingService.relistListing(listing.getId()));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, relistError.getErrorCode());

        assertEquals(
                status,
                listingRepository.findById(listing.getId()).orElseThrow().getStatus());
        assertTrue(notificationsForListing(listing.getId()).isEmpty());
        verifyNoInteractions(publisher);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void soldAndRelistMissingListingReturnNotFound() {
        UUID missing = UUID.randomUUID();

        assertThrows(ResourceNotFoundException.class, () -> listingService.markListingSold(missing));
        assertThrows(ResourceNotFoundException.class, () -> listingService.relistListing(missing));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void soldAndRelistRequireMatchingPersonalOrStoreContext() {
        Listing personal = createTestListing("Personal item", testUser, testCity, testCategory);
        User stranger = createTestUser("stranger-owner@example.com");
        setupSecurityContext(stranger);
        ResponseStatusException markDenied =
                assertThrows(ResponseStatusException.class, () -> listingService.markListingSold(personal.getId()));
        assertEquals(HttpStatus.FORBIDDEN, markDenied.getStatusCode());
        assertEquals(
                ListingStatus.AVAILABLE,
                listingRepository.findById(personal.getId()).orElseThrow().getStatus());

        Store ownStore = createStore(testUser, "personal-cross-context");
        selectStore(ownStore);
        setupSecurityContext(testUser);
        ResponseStatusException personalWithStore =
                assertThrows(ResponseStatusException.class, () -> listingService.markListingSold(personal.getId()));
        assertEquals(HttpStatus.FORBIDDEN, personalWithStore.getStatusCode());

        Listing soldPersonal = listingWithStatus("Sold personal", testUser, ListingStatus.SOLD);
        setupSecurityContext(stranger);
        ResponseStatusException relistDenied =
                assertThrows(ResponseStatusException.class, () -> listingService.relistListing(soldPersonal.getId()));
        assertEquals(HttpStatus.FORBIDDEN, relistDenied.getStatusCode());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void storeSoldAndRelistRecordOwnerActivityOnce() {
        Store store = createStore(testUser, "sold-activity");
        Listing listing = createStoreListing(store, testUser, "Store jacket");
        selectStore(store);

        assertEquals(
                ListingStatus.SOLD,
                listingService.markListingSold(listing.getId()).getStatus());
        List<StoreActivity> activities = activitiesForStore(store.getId());
        assertEquals(1, activities.size());
        assertEquals("LISTING_SOLD", activities.getFirst().getAction());
        assertEquals(testUser.getId(), activities.getFirst().getActorId());
        assertEquals(listing.getId(), activities.getFirst().getTargetId());

        listingService.markListingSold(listing.getId());
        assertEquals(1, activitiesForStore(store.getId()).size());

        assertEquals(
                ListingStatus.AVAILABLE,
                listingService.relistListing(listing.getId()).getStatus());
        activities = activitiesForStore(store.getId());
        assertEquals(2, activities.size());
        assertEquals(
                List.of("LISTING_SOLD", "LISTING_RELISTED"),
                activities.stream().map(StoreActivity::getAction).toList());
        assertEquals(
                List.of(listing.getId(), listing.getId()),
                activities.stream().map(StoreActivity::getTargetId).toList());
        assertEquals(
                List.of(testUser.getId(), testUser.getId()),
                activities.stream().map(StoreActivity::getActorId).toList());

        listingService.relistListing(listing.getId());
        assertEquals(2, activitiesForStore(store.getId()).size());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void storeManagerCanMarkSoldAndRelistButNotificationsExcludeOwnerAndActingManager() {
        Store store = createStore(testUser, "sold-manager");
        User manager = createTestUser("sold-manager@example.com");
        grantManager(store, manager);
        Listing listing = createStoreListing(store, manager, "Manager sold jacket");
        User favoriteBuyer = createTestUser("manager-favorite-buyer@example.com");
        User offerBuyer = createTestUser("manager-offer-buyer@example.com");
        addFavoriteFixture(listing, favoriteBuyer);
        createOfferFixture(listing, offerBuyer, OfferStatus.PENDING);
        addFavoriteFixture(listing, testUser);
        createOfferFixture(listing, testUser, OfferStatus.PENDING);
        addFavoriteFixture(listing, manager);
        createOfferFixture(listing, manager, OfferStatus.PENDING);
        selectStore(store);
        setupSecurityContext(manager);

        ListingDto sold = listingService.markListingSold(listing.getId());

        assertEquals(ListingStatus.SOLD, sold.getStatus());
        List<Notification> notifications = notificationsForListing(listing.getId());
        assertEquals(1, notifications.size());
        assertEquals(
                Set.of(offerBuyer.getId()),
                notifications.stream().map(Notification::getUserId).collect(java.util.stream.Collectors.toSet()));
        assertTrue(notifications.stream()
                .noneMatch(notification -> notification.getUserId().equals(favoriteBuyer.getId())));
        List<StoreActivity> activities = activitiesForStore(store.getId());
        assertEquals(1, activities.size());
        assertEquals("LISTING_SOLD", activities.getFirst().getAction());
        assertEquals(manager.getId(), activities.getFirst().getActorId());
        assertEquals(listing.getId(), activities.getFirst().getTargetId());

        clearInvocations(publisher);
        assertEquals(
                ListingStatus.AVAILABLE,
                listingService.relistListing(listing.getId()).getStatus());
        activities = activitiesForStore(store.getId());
        assertEquals(2, activities.size());
        assertEquals("LISTING_RELISTED", activities.get(1).getAction());
        assertEquals(manager.getId(), activities.get(1).getActorId());
        assertEquals(1, notificationsForListing(listing.getId()).size());
        verifyNoInteractions(publisher);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void revokedManagerAndUnselectedOrMismatchedStoreAreForbidden() {
        Store store = createStore(testUser, "sold-revoked");
        User manager = createTestUser("revoked-sold-manager@example.com");
        Permission grant = grantManager(store, manager);
        Listing listing = createStoreListing(store, manager, "Revoked store listing");
        selectStore(store);
        setupSecurityContext(manager);
        permissionRepository.delete(grant);
        permissionRepository.flush();

        ResponseStatusException revoked =
                assertThrows(ResponseStatusException.class, () -> listingService.markListingSold(listing.getId()));
        assertEquals(HttpStatus.FORBIDDEN, revoked.getStatusCode());

        RequestContextHolder.resetRequestAttributes();
        setupSecurityContext(testUser);
        ResponseStatusException unselected =
                assertThrows(ResponseStatusException.class, () -> listingService.markListingSold(listing.getId()));
        assertEquals(HttpStatus.FORBIDDEN, unselected.getStatusCode());

        Store otherStore = createStore(testUser, "sold-mismatch");
        selectStore(otherStore);
        ResponseStatusException mismatched =
                assertThrows(ResponseStatusException.class, () -> listingService.markListingSold(listing.getId()));
        assertEquals(HttpStatus.FORBIDDEN, mismatched.getStatusCode());
        assertEquals(
                ListingStatus.AVAILABLE,
                listingRepository.findById(listing.getId()).orElseThrow().getStatus());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void failedNotificationRollsBackSoldStatusActivityAndNotificationsThenAllowsRetry(boolean synchronousFailure) {
        Store store = createStore(testUser, "sold-rollback");
        Listing listing = createStoreListing(store, testUser, "Rollback jacket");
        User buyer = createTestUser("rollback-buyer@example.com");
        createOfferFixture(listing, buyer, OfferStatus.PENDING);
        selectStore(store);
        if (synchronousFailure) {
            when(publisher.dispatchNotificationEvent(any()))
                    .thenThrow(new IllegalStateException("AppSync unavailable"));
        } else {
            when(publisher.dispatchNotificationEvent(any()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("AppSync unavailable")));
        }

        if (synchronousFailure) {
            assertThrows(IllegalStateException.class, () -> listingService.markListingSold(listing.getId()));
        } else {
            assertThrows(CompletionException.class, () -> listingService.markListingSold(listing.getId()));
        }

        assertEquals(
                ListingStatus.AVAILABLE,
                listingRepository.findById(listing.getId()).orElseThrow().getStatus());
        assertTrue(notificationsForListing(listing.getId()).isEmpty());
        assertTrue(activitiesForStore(store.getId()).isEmpty());

        doReturn(CompletableFuture.completedFuture(null)).when(publisher).dispatchNotificationEvent(any());
        assertEquals(
                ListingStatus.SOLD,
                listingService.markListingSold(listing.getId()).getStatus());
        assertEquals(1, notificationsForListing(listing.getId()).size());
        assertEquals(1, activitiesForStore(store.getId()).size());
        verify(publisher, times(2)).dispatchNotificationEvent(any());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void soldNotificationsAreCappedAtFiveHundredRecipientsInDeterministicOrder() {
        Listing listing = createTestListing("Capped jacket", testUser, testCity, testCategory);
        List<User> offerUsers = new ArrayList<>();
        for (int index = 0; index < 502; index++) {
            offerUsers.add(User.builder()
                    .id(UUID.randomUUID())
                    .slug("cap-offer-" + index + "-" + UUID.randomUUID())
                    .email("cap-offer-" + index + "@example.com")
                    .firstName("Cap")
                    .lastName("User")
                    .build());
        }
        List<User> savedUsers = userRepository.saveAllAndFlush(offerUsers);
        List<Offer> offers = new ArrayList<>();
        for (User user : savedUsers) {
            Offer offer = new Offer();
            offer.setListing(listing);
            offer.setUser(user);
            offer.setPrice(new BigDecimal("50.00"));
            offer.setDeliveryTypes(new String[] {"MEETUP"});
            offer.setMessage("Offer");
            offer.setStatus(OfferStatus.PENDING);
            offers.add(offer);
        }
        offerRepository.saveAllAndFlush(offers);

        listingService.markListingSold(listing.getId());

        List<Notification> notifications = notificationsForListing(listing.getId());
        assertEquals(500, notifications.size());
        ArgumentCaptor<Notification> dispatched = ArgumentCaptor.forClass(Notification.class);
        verify(publisher, times(500)).dispatchNotificationEvent(dispatched.capture());
        List<UUID> notifiedOrder =
                dispatched.getAllValues().stream().map(Notification::getUserId).toList();
        assertEquals(500, new LinkedHashSet<>(notifiedOrder).size());
        Set<UUID> createdIds = savedUsers.stream().map(User::getId).collect(java.util.stream.Collectors.toSet());
        assertTrue(createdIds.containsAll(notifiedOrder));
        assertEquals(notifiedOrder.stream().sorted().toList(), notifiedOrder);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void getListingReturnsAvailableAndSoldOnly() {
        Listing listing = createTestListing("Visible detail", testUser, testCity, testCategory);
        User buyer = createTestUser("detail-buyer@example.com");
        addFavoriteFixture(listing, buyer);
        assertEquals(
                ListingStatus.AVAILABLE,
                listingService.getListing(listing.getId()).getStatus());

        listing.setStatus(ListingStatus.SOLD);
        listingRepository.saveAndFlush(listing);
        ListingDto sold = listingService.getListing(listing.getId());
        assertEquals(ListingStatus.SOLD, sold.getStatus());

        setupSecurityContext(buyer);
        assertTrue(listingService.getListing(listing.getId()).isLiked());

        for (ListingStatus status : List.of(
                ListingStatus.AWAITING_ASSETS,
                ListingStatus.PENDING,
                ListingStatus.REJECTED_CONTENT,
                ListingStatus.HIDDEN)) {
            listing.setStatus(status);
            listingRepository.saveAndFlush(listing);
            assertThrows(ResourceNotFoundException.class, () -> listingService.getListing(listing.getId()));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void favoritesIncludeSoldListingsAndRejectAddingSoldListings() {
        User seller = createTestUser("favorite-seller@example.com");
        User buyer = createTestUser("favorite-buyer@example.com");
        Listing listing = createTestListing("Favorite jacket", seller, testCity, testCategory);
        setupSecurityContext(buyer);
        listingService.addFavorite(listing.getId());
        setupSecurityContext(seller);
        listingService.markListingSold(listing.getId());

        setupSecurityContext(buyer);
        List<ListingSummaryDto> favorites =
                listingService.getFavorites(20, 0, null).items();
        assertEquals(1, favorites.size());
        assertEquals(listing.getId(), favorites.getFirst().getId());
        assertEquals(ListingStatus.SOLD, favorites.getFirst().getStatus());
        BadRequestException favoriteSold =
                assertThrows(BadRequestException.class, () -> listingService.addFavorite(listing.getId()));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, favoriteSold.getErrorCode());

        Listing hiddenFavorite = createTestListing("Hidden favorite", seller, testCity, testCategory);
        favoriteRepository.saveAndFlush(favoriteFixture(hiddenFavorite, buyer));
        hiddenFavorite.setStatus(ListingStatus.HIDDEN);
        listingRepository.saveAndFlush(hiddenFavorite);

        List<ListingSummaryDto> filtered =
                listingService.getFavorites(20, 0, null).items();
        assertEquals(
                List.of(listing.getId()),
                filtered.stream().map(ListingSummaryDto::getId).toList());

        listingService.removeFavorite(listing.getId());
        assertTrue(listingService.getFavorites(20, 0, null).items().isEmpty());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void assetUploadAndReplacementAreBlockedForSoldListings() {
        Listing listing = listingWithStatus("Sold assets", testUser, ListingStatus.SOLD);

        BadRequestException uploadError =
                assertThrows(BadRequestException.class, () -> listingService.uploadAssets(listing.getId(), List.of()));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, uploadError.getErrorCode());
        BadRequestException replaceError =
                assertThrows(BadRequestException.class, () -> listingService.replaceAssets(listing.getId(), List.of()));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, replaceError.getErrorCode());

        verifyNoInteractions(assetService);
        assertEquals(
                ListingStatus.SOLD,
                listingRepository.findById(listing.getId()).orElseThrow().getStatus());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void offerGuardsApplyToSoldListingsAndRelistResumesPendingOffers() {
        Listing listing = createTestListing("Sold offers listing", testUser, testCity, testCategory);
        User cancelBuyer = createTestUser("cancel-buyer@example.com");
        User refuseBuyer = createTestUser("refuse-buyer@example.com");
        User pendingBuyer = createTestUser("pending-sold-buyer@example.com");
        User blockedCreateBuyer = createTestUser("blocked-create-buyer@example.com");
        Offer cancelOffer = createOfferFixture(listing, cancelBuyer, OfferStatus.PENDING);
        Offer refuseOffer = createOfferFixture(listing, refuseBuyer, OfferStatus.PENDING);
        Offer pendingOffer = createOfferFixture(listing, pendingBuyer, OfferStatus.PENDING);
        listingService.markListingSold(listing.getId());

        setupSecurityContext(blockedCreateBuyer);
        BadRequestException createError = assertThrows(
                BadRequestException.class,
                () -> offerService.createOffer(
                        listing.getId(),
                        new CreateOfferRequest(new BigDecimal("25.00"), List.of(ContactType.MEETUP), "Offer")));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, createError.getErrorCode());
        assertEquals(3, offerRepository.findAll().size());

        setupSecurityContext(pendingBuyer);
        BadRequestException updateError = assertThrows(
                BadRequestException.class,
                () -> offerService.updateOffer(
                        listing.getId(),
                        pendingOffer.getId(),
                        new CreateOfferRequest(new BigDecimal("30.00"), List.of(ContactType.MEETUP), "Updated")));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, updateError.getErrorCode());

        setupSecurityContext(testUser);
        BadRequestException acceptError = assertThrows(
                BadRequestException.class, () -> offerService.acceptOffer(listing.getId(), pendingOffer.getId()));
        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, acceptError.getErrorCode());
        assertEquals(
                OfferStatus.REFUSED,
                offerService.refuseOffer(listing.getId(), refuseOffer.getId()).status());

        setupSecurityContext(cancelBuyer);
        offerService.deleteOffer(listing.getId(), cancelOffer.getId());
        assertTrue(offerRepository.findById(cancelOffer.getId()).isEmpty());

        setupSecurityContext(testUser);
        assertEquals(
                ListingStatus.AVAILABLE,
                listingService.relistListing(listing.getId()).getStatus());
        assertEquals(
                OfferStatus.ACCEPTED,
                offerService.acceptOffer(listing.getId(), pendingOffer.getId()).status());

        setupSecurityContext(blockedCreateBuyer);
        assertEquals(
                OfferStatus.PENDING,
                offerService
                        .createOffer(
                                listing.getId(),
                                new CreateOfferRequest(new BigDecimal("25.00"), List.of(ContactType.MEETUP), "Offer"))
                        .status());
    }

    @ParameterizedTest
    @EnumSource(
            value = ListingStatus.class,
            names = {"AWAITING_ASSETS", "PENDING", "REJECTED_CONTENT", "HIDDEN"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void offerCreationRequiresAvailableListing(ListingStatus status) {
        Listing listing = listingWithStatus("Unavailable offer listing", testUser, status);
        User buyer = createTestUser("unavailable-offer-buyer@example.com");
        setupSecurityContext(buyer);

        BadRequestException error = assertThrows(
                BadRequestException.class,
                () -> offerService.createOffer(
                        listing.getId(),
                        new CreateOfferRequest(new BigDecimal("25.00"), List.of(ContactType.MEETUP), "Offer")));

        assertEquals(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, error.getErrorCode());
        assertTrue(offerRepository.findAll().isEmpty());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void updateAndDeleteRemainAllowedWhileSold() {
        Listing listing = listingWithStatus("Editable sold listing", testUser, ListingStatus.SOLD);
        ListingDto update = ListingDto.builder()
                .title("Updated sold listing")
                .price(new BigDecimal("120.00"))
                .quantity(2)
                .condition(Condition.VERY_GOOD)
                .contactTypes(List.of(ContactType.MEETUP))
                .categoryId(testCategory.getId())
                .cityIds(List.of(testCity.getId()))
                .build();

        ListingDto updated = listingService.updateListing(listing.getId(), update);

        assertEquals("Updated sold listing", updated.getTitle());
        assertEquals(ListingStatus.SOLD, updated.getStatus());

        listingService.deleteListing(listing.getId());
        assertTrue(listingRepository.findById(listing.getId()).isEmpty());
    }

    private List<Notification> notificationsForListing(UUID listingId) {
        return notificationRepository.findAll().stream()
                .filter(notification -> listingId.equals(notification.getListingId()))
                .toList();
    }

    private List<StoreActivity> activitiesForStore(UUID storeId) {
        return storeActivityRepository.findAll().stream()
                .filter(activity -> storeId.equals(activity.getStoreId()))
                .sorted(Comparator.comparing(StoreActivity::getCreatedAt)
                        .thenComparing(
                                (StoreActivity activity) -> activity.getId().toString()))
                .toList();
    }

    private Store createStore(User owner, String slug) {
        return storeRepository.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(owner)
                .slug(slug)
                .shopName("Shop " + slug)
                .build());
    }

    private Listing createStoreListing(Store store, User creator, String title) {
        Listing listing = createTestListing(title, creator, testCity, testCategory);
        listing.setStore(store);
        return listingRepository.saveAndFlush(listing);
    }

    private Listing listingWithStatus(String title, User owner, ListingStatus status) {
        Listing listing = createTestListing(title, owner, testCity, testCategory);
        listing.setStatus(status);
        return listingRepository.saveAndFlush(listing);
    }

    private Permission grantManager(Store store, User manager) {
        Permission permission = new Permission();
        permission.setUser(manager);
        permission.setResourceType(ResourceType.STORE);
        permission.setResourceId(store.getId());
        permission.setType(PermissionType.MANAGER);
        return permissionRepository.saveAndFlush(permission);
    }

    private void selectStore(Store store) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(StoreContext.ACTIVE_STORE_ATTRIBUTE, store);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private Offer createOfferFixture(Listing listing, User buyer, OfferStatus status) {
        Offer offer = new Offer();
        offer.setListing(listing);
        offer.setUser(buyer);
        offer.setPrice(new BigDecimal("50.00"));
        offer.setDeliveryTypes(new String[] {"MEETUP"});
        offer.setMessage("Offer");
        offer.setStatus(status);
        return offerRepository.saveAndFlush(offer);
    }

    private Favorite favoriteFixture(Listing listing, User user) {
        Favorite favorite = new Favorite();
        favorite.setListing(listing);
        favorite.setUser(user);
        return favorite;
    }

    private Favorite addFavoriteFixture(Listing listing, User user) {
        return favoriteRepository.saveAndFlush(favoriteFixture(listing, user));
    }
}
