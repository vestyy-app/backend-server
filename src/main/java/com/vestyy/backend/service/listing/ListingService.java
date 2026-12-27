package com.vestyy.backend.service.listing;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.entity.enums.OfferStatus;
import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestio.common.event.payload.ListingSoldNotificationPayload;
import com.vestyy.backend.config.listing.ListingSearchProperties;
import com.vestyy.backend.config.listing.ListingSuggestionProperties;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.dto.listing.ListingSearchFilters;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.catalog.Size;
import com.vestyy.backend.entity.listing.Favorite;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.mapper.listing.ListingMapper;
import com.vestyy.backend.mapper.listing.ListingSummaryMapper;
import com.vestyy.backend.repository.listing.FavoriteRepository;
import com.vestyy.backend.repository.listing.ListingRecommendationRepository;
import com.vestyy.backend.repository.listing.ListingRepository;
import com.vestyy.backend.repository.listing.ListingSearchSpecification;
import com.vestyy.backend.repository.listing.ListingSummaryRepository;
import com.vestyy.backend.repository.offer.OfferRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.asset.AssetService;
import com.vestyy.backend.service.asset.AssetService.UploadedAsset;
import com.vestyy.backend.service.catalog.CatalogService;
import com.vestyy.backend.service.notification.NotificationService;
import com.vestyy.backend.service.offer.OfferService;
import com.vestyy.backend.service.permission.PermissionService;
import com.vestyy.backend.validation.listing.ListingColors;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Service for managing product listings. Handles creation, retrieval, updates, and deletion of
 * listings, including authorization checks.
 */
@Service
@RequiredArgsConstructor
public class ListingService {

    private static final List<ListingStatus> DETAIL_VISIBLE_STATUSES =
            List.of(ListingStatus.AVAILABLE, ListingStatus.SOLD);
    private static final List<OfferStatus> SOLD_NOTIFICATION_OFFER_STATUSES =
            List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED);
    private static final int SOLD_NOTIFICATION_RECIPIENT_LIMIT = 500;

    private final CatalogService catalogService;
    private final ListingRepository listingRepository;
    private final ListingMapper listingMapper;
    private final UserContext userContext;
    private final PermissionService permissionService;
    private final AssetService assetService;
    private final FavoriteRepository favoriteRepository;
    private final OfferRepository offerRepository;
    private final OfferService offerService;
    private final NotificationService notificationService;
    private final ListingSummaryRepository listingSummaryRepository;
    private final ListingRecommendationRepository listingRecommendationRepository;
    private final ListingSummaryMapper listingSummaryMapper;

    private final ListingSuggestionProperties listingSuggestionProperties;
    private final ListingSearchProperties listingSearchProperties;
    private final ListingNormalizationService listingNormalizationService;

    /**
     * Returns available alternatives, excluding the source listing. Ranks category matches with
     * similar titles and a shared city first, then similar titles in the category, category and
     * city, category alone, and city alone. Within each tier, title similarity, creation time and
     * ID break ties. The configured title threshold determines strong matches; at most two listings
     * per publisher qualify before pagination. Requires PostgreSQL title-similarity support.
     *
     * @param id available source listing ID
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @return ranked listing summaries and pagination metadata
     * @throws ResourceNotFoundException if the source listing is missing or is not available
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getSuggestions(UUID id, int size, int page) {
        requirePublicListing(id);
        Page<ListingSummaryDto> result = listingRecommendationRepository.suggestions(
                id,
                ListingStatus.AVAILABLE,
                listingSuggestionProperties.titleSimilarityThreshold(),
                userContext.getOptionalViewerId(),
                userContext.getViewerAuthenticatedAt(),
                PageRequest.of(page, size));
        if (result.isEmpty()) {
            return PaginationMapper.from(result);
        }
        List<UUID> listingIds =
                result.getContent().stream().map(ListingSummaryDto::getId).toList();
        return listingSummaryMapper.toPaginatedResult(
                result,
                listingRecommendationRepository.colors(listingIds),
                listingRecommendationRepository.cities(listingIds),
                listingRecommendationRepository.sizes(listingIds));
    }

    /**
     * Returns the source publisher's other available listings, newest first. Excludes the source
     * listing and does not apply the suggestion limit per publisher.
     *
     * @param id available source listing ID
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @return publisher listing summaries and pagination metadata
     * @throws ResourceNotFoundException if the source listing is missing or is not available
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getPublisherListings(UUID id, int size, int page) {
        requirePublicListing(id);
        Page<ListingSummaryDto> result = listingRecommendationRepository.publisherListings(
                id,
                ListingStatus.AVAILABLE,
                userContext.getOptionalViewerId(),
                userContext.getViewerAuthenticatedAt(),
                PageRequest.of(page, size));
        if (result.isEmpty()) {
            return PaginationMapper.from(result);
        }
        List<UUID> listingIds =
                result.getContent().stream().map(ListingSummaryDto::getId).toList();
        return listingSummaryMapper.toPaginatedResult(
                result,
                listingRecommendationRepository.colors(listingIds),
                listingRecommendationRepository.cities(listingIds),
                listingRecommendationRepository.sizes(listingIds));
    }

    private void requirePublicListing(UUID id) {
        if (!listingRepository.existsByIdAndStatus(id, ListingStatus.AVAILABLE)) {
            throw new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found");
        }
    }

    /**
     * Creates a listing for the selected shop or regular user in AWAITING_ASSETS status and
     * notifies the owner. The request cannot override the initial status; selected sizes must match
     * the category's size group.
     *
     * @param dto The listing data transfer object.
     * @return The created listing as a {@link ListingDto}.
     * @throws ResourceNotFoundException if the category, a city or a size is not found.
     * @throws BadRequestException if a selected size does not belong to the category's size group.
     */
    @Transactional
    public ListingDto createListing(ListingDto dto) {
        List<String> normalizedColors = ListingColors.normalize(dto.getColors());
        User user = userContext.getCurrentUser();
        Store activeStore = userContext.getActiveStore();
        if (activeStore != null) {
            activeStore = permissionService.requireStore(activeStore.getId(), StoreCapability.CREATE_LISTINGS);
        }

        Category category = catalogService.getCategory(dto.getCategoryId());
        Listing listing = listingMapper.toEntity(dto);
        listing.setColors(normalizedColors);
        listing.setStore(activeStore);
        listing.setUser(user);
        listing.setCategory(category);
        if (dto.getCityIds() != null && !dto.getCityIds().isEmpty()) {
            List<City> cities = catalogService.getCities(dto.getCityIds());
            listing.setCities(new LinkedHashSet<>(cities));
        }

        if (dto.getSizeIds() != null && !dto.getSizeIds().isEmpty()) {
            List<Size> sizes = catalogService.getSizes(dto.getSizeIds());
            catalogService.validateCategorySizes(listing.getCategory(), sizes);
            listing.setSizes(new LinkedHashSet<>(sizes));
        }

        // Listing status is controlled by the asset workflow, never by the request body.
        listing.setStatus(ListingStatus.AWAITING_ASSETS);
        Listing saved = listingRepository.save(listing);
        permissionService.record(saved.getStore(), "LISTING_CREATED", saved.getId());
        notificationService.notifyUserListingCreated(saved.getOwner().getId(), saved.getTitle(), saved.getId());
        return listingMapper.toDto(saved);
    }

    /**
     * Retrieves an available or sold listing by its unique identifier.
     *
     * @param id The UUID of the listing.
     * @return The listing as a {@link ListingDto}.
     * @throws ResourceNotFoundException if the listing is missing or is not publicly visible.
     */
    @Transactional(readOnly = true)
    public ListingDto getListing(UUID id) {
        ListingRepository.Detail detail = listingRepository
                .findDetail(
                        id,
                        DETAIL_VISIBLE_STATUSES,
                        userContext.getOptionalViewerId(),
                        userContext.getViewerAuthenticatedAt())
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));
        ListingDto dto = listingMapper.toDto(detail.getListing());
        dto.setLiked(detail.getLiked());
        return dto;
    }

    /**
     * Marks an available listing as sold, records store activity and notifies users with active
     * offers. Repeated requests for a sold listing return it without further effects;
     * notification dispatch failure rolls back the status, activity and notifications.
     *
     * @param id The UUID of the listing.
     * @return The sold listing as a {@link ListingDto}.
     * @throws ResourceNotFoundException if the listing is not found.
     * @throws ResponseStatusException if the current user cannot manage the listing.
     * @throws BadRequestException if the listing is neither available nor already sold.
     */
    @Transactional
    public ListingDto markListingSold(UUID id) {
        Listing listing = listingRepository
                .findForUpdateById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));
        User currentUser = userContext.getCurrentUser();
        if (!permissionService.canManageListing(listing, currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unauthorized to mark this listing as sold");
        }
        if (listing.getStatus() == ListingStatus.SOLD) {
            return listingMapper.toDto(listing);
        }
        if (listing.getStatus() != ListingStatus.AVAILABLE) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, "Only available listings can be marked as sold");
        }
        listing.setStatus(ListingStatus.SOLD);
        permissionService.record(listing.getStore(), "LISTING_SOLD", id);
        notifyListingSold(listing, currentUser);
        return listingMapper.toDto(listing);
    }

    /**
     * Relists a sold listing as available, records store activity and leaves existing offers
     * unchanged. Repeated requests for an available listing return it without further effects.
     *
     * @param id The UUID of the listing.
     * @return The relisted listing as a {@link ListingDto}.
     * @throws ResourceNotFoundException if the listing is not found.
     * @throws ResponseStatusException if the current user cannot manage the listing.
     * @throws BadRequestException if the listing is neither sold nor already available.
     */
    @Transactional
    public ListingDto relistListing(UUID id) {
        Listing listing = listingRepository
                .findForUpdateById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));
        User currentUser = userContext.getCurrentUser();
        if (!permissionService.canManageListing(listing, currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unauthorized to relist this listing");
        }
        if (listing.getStatus() == ListingStatus.AVAILABLE) {
            return listingMapper.toDto(listing);
        }
        if (listing.getStatus() != ListingStatus.SOLD) {
            throw new BadRequestException(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, "Only sold listings can be relisted");
        }
        listing.setStatus(ListingStatus.AVAILABLE);
        permissionService.record(listing.getStore(), "LISTING_RELISTED", id);
        return listingMapper.toDto(listing);
    }

    private void notifyListingSold(Listing listing, User actingUser) {
        Set<UUID> excludedUsers = new LinkedHashSet<>();
        excludedUsers.add(listing.getOwner().getId());
        excludedUsers.add(actingUser.getId());
        List<UUID> excludedUserIds = new ArrayList<>(excludedUsers);
        PageRequest recipientLimit = PageRequest.of(0, SOLD_NOTIFICATION_RECIPIENT_LIMIT);
        Set<UUID> recipients = new TreeSet<>(offerRepository.findSaleNotificationRecipientIds(
                listing.getId(), SOLD_NOTIFICATION_OFFER_STATUSES, excludedUserIds, recipientLimit));
        ListingSoldNotificationPayload payload = new ListingSoldNotificationPayload(listing.getTitle());
        recipients.stream()
                .filter(recipient -> !excludedUsers.contains(recipient))
                .limit(SOLD_NOTIFICATION_RECIPIENT_LIMIT)
                .forEach(recipient -> notificationService.notifyUser(
                        recipient, NotificationType.LISTING_SOLD, payload, listing.getId()));
    }

    /**
     * Retrieves available listings, newest first, with ID as a stable tie-breaker.
     *
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @return listing summaries and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getAllListings(int size, int page) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        return PaginationMapper.from(listingSummaryRepository.available(pageable));
    }

    /**
     * Searches available listings using the supplied filters. Includes descendant categories when
     * requested. PostgreSQL ranks eligible results using configurable exact, fuzzy, phonetic and
     * recency weights before pagination; recency alone never admits a result.
     *
     * @param filters search criteria, including optional category and subcategory expansion
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @return matching listing summaries and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> searchListings(ListingSearchFilters filters, int size, int page) {
        Pageable pageable = PageRequest.of(page, size);
        Set<UUID> categoryIds = catalogService.getCategoryIds(
                filters.categoryId(), Boolean.TRUE.equals(filters.includeSubcategories()));
        String normalizedQuery = listingNormalizationService.normalize(filters.query());
        return PaginationMapper.from(listingSummaryRepository.page(
                ListingSearchSpecification.matching(filters, categoryIds, listingSearchProperties, normalizedQuery),
                pageable));
    }

    /**
     * Updates an existing listing. Verifies that the currently authenticated user is the owner of
     * the listing.
     *
     * @param id The UUID of the listing to update.
     * @param dto The updated listing data.
     * @return The updated listing as a {@link ListingDto}.
     * @throws ResourceNotFoundException if the listing or a referenced category, city or size is
     *     not found.
     * @throws ResponseStatusException if the current user is not the owner of the listing.
     * @throws BadRequestException if sizes do not match the category or a removed delivery option
     *     is used by an offer.
     */
    @Transactional
    public ListingDto updateListing(UUID id, ListingDto dto) {
        Listing listing = listingRepository
                .findForUpdateById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));

        User currentUser = userContext.getCurrentUser();
        if (!permissionService.canManageListing(listing, currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unauthorized to update this listing");
        }

        List<String> normalizedColors = ListingColors.normalize(dto.getColors());
        permissionService.record(listing.getStore(), "LISTING_UPDATED", id);
        offerService.validateListingContactTypes(listing, dto.getContactTypes());
        listingMapper.updateListingFromDto(dto, listing);
        listing.setColors(normalizedColors);

        if (dto.getCityIds() != null) {
            List<City> cities = catalogService.getCities(dto.getCityIds());
            listing.setCities(new LinkedHashSet<>(cities));
        }

        if (dto.getCategoryId() != null
                && !dto.getCategoryId().equals(listing.getCategory().getId())) {
            Category category = catalogService.getCategory(dto.getCategoryId());
            listing.setCategory(category);
        }

        if (dto.getSizeIds() != null) {
            List<Size> sizes = catalogService.getSizes(dto.getSizeIds());
            listing.setSizes(new LinkedHashSet<>(sizes));
        }

        catalogService.validateCategorySizes(
                listing.getCategory(), new ArrayList<>(listing.getSizes() == null ? Set.of() : listing.getSizes()));
        return listingMapper.toDto(listingRepository.save(listing));
    }

    /**
     * Appends the image references of a listing owned by the current user. Uploads originals,
     * changes the listing status to AWAITING_ASSETS, and queues image optimization. Holds the
     * listing lock through queue publication.
     *
     * @param id listing ID
     * @param images images to upload; at least one must be non-empty
     * @return listing with the updated image references and status
     * @throws ResourceNotFoundException if the listing does not exist
     * @throws ResponseStatusException if the current user does not own the listing
     * @throws ResponseStatusException if image validation fails
     */
    @Transactional
    public ListingDto uploadAssets(UUID id, List<MultipartFile> images) {
        return saveAssets(id, images, false);
    }

    /**
     * Replaces the image references of a listing owned by the current user. Uploads originals,
     * changes the listing status to AWAITING_ASSETS, and queues image optimization. Holds the
     * listing lock through queue publication.
     *
     * @param id listing ID
     * @param images images to upload; at least one must be non-empty
     * @return listing with the updated image references and status
     * @throws ResourceNotFoundException if the listing does not exist
     * @throws ResponseStatusException if the current user does not own the listing
     * @throws ResponseStatusException if image validation fails
     */
    @Transactional
    public ListingDto replaceAssets(UUID id, List<MultipartFile> images) {
        return saveAssets(id, images, true);
    }

    private ListingDto saveAssets(UUID id, List<MultipartFile> images, boolean replace) {
        Listing listing = listingRepository
                .findForUpdateById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));
        User currentUser = userContext.getCurrentUser();
        if (!permissionService.canManageListing(listing, currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unauthorized to upload listing assets");
        }
        if (listing.getStatus() == ListingStatus.SOLD) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, "Cannot change assets of a sold listing");
        }

        permissionService.record(listing.getStore(), "LISTING_IMAGES_UPDATED", id);
        List<UploadedAsset> assets = assetService.uploadListingImages(listing.getId(), images);
        if (listing.getAssetKeys() == null) {
            listing.setAssetKeys(new ArrayList<>());
        }

        if (replace) {
            listing.getAssetKeys().clear();
        }
        listing.getAssetKeys().addAll(assets.stream().map(UploadedAsset::id).toList());
        listing.setStatus(ListingStatus.AWAITING_ASSETS);
        // Keep the row locked through SQS publication so the optimizer sees the committed assets.
        listingRepository.flush();
        ListingDto result = listingMapper.toDto(listing);
        assetService.queueListingImageOptimization(listing.getOwner().getId(), listing.getId(), assets);
        return result;
    }

    /**
     * Deletes an existing listing. Verifies that the currently authenticated user is the owner of
     * the listing.
     *
     * @param id The UUID of the listing to delete.
     * @throws ResourceNotFoundException if the listing is not found.
     * @throws ResponseStatusException if the current user is not the owner of the listing.
     */
    @Transactional
    public void deleteListing(UUID id) {
        Listing listing = listingRepository
                .findForUpdateById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));

        User currentUser = userContext.getCurrentUser();
        if (!permissionService.canManageListing(listing, currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unauthorized to delete this listing");
        }

        permissionService.record(listing.getStore(), "LISTING_DELETED", id);
        listingRepository.delete(listing);
    }

    /**
     * Adds a listing to the current user's favorites if it is not already saved.
     *
     * @param id The UUID of the listing.
     * @throws ResourceNotFoundException if the listing is not found.
     * @throws BadRequestException if the listing belongs to the current user or is sold.
     */
    @Transactional
    public void addFavorite(UUID id) {
        User user = userContext.getCurrentUser();
        Listing listing = getListingForFavoriteMutation(id, user, true);
        if (listing.getStatus() == ListingStatus.SOLD) {
            throw new BadRequestException(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, "Listing is not available");
        }
        if (favoriteRepository.existsByUserAndListing(user, listing)) {
            return;
        }

        Favorite favorite = new Favorite();
        favorite.setUser(user);
        favorite.setListing(listing);
        favoriteRepository.save(favorite);
    }

    /**
     * Removes a listing from the current user's favorites if it was saved.
     *
     * @param id The UUID of the listing.
     * @throws ResourceNotFoundException if the listing is not found.
     * @throws BadRequestException if the listing belongs to the current user.
     */
    @Transactional
    public void removeFavorite(UUID id) {
        User user = userContext.getCurrentUser();
        Listing listing = getListingForFavoriteMutation(id, user, false);
        favoriteRepository.deleteByUserAndListing(user, listing);
    }

    /**
     * Retrieves the current user's available or sold favorited listings, most recently saved
     * first.
     *
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @param listingIds optional listing IDs to match; null includes all favorites, an empty list
     *     matches none
     * @return saved listing summaries and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getFavorites(int size, int page, List<UUID> listingIds) {
        return PaginationMapper.from(listingSummaryRepository.favorites(
                userContext.getCurrentUser().getId(), listingIds, PageRequest.of(page, size)));
    }

    private Listing getListingForFavoriteMutation(UUID id, User user, boolean adding) {
        // Only creation needs serialization for the existence check and unique favorite pair.
        Listing listing = (adding ? listingRepository.findForFavoriteMutationById(id) : listingRepository.findById(id))
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));

        if (listing.getOwner().getId().equals(user.getId())) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_CANNOT_FAVORITE_OWN_LISTING,
                    "Cannot change the favorite status of your own listing");
        }
        return listing;
    }

    /**
     * Returns the current user's AWAITING_ASSETS, PENDING and REJECTED_CONTENT listings, newest
     * first.
     *
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @return listing summaries and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getPendingListingsForUser(int size, int page) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Store store = userContext.getActiveStore();
        List<ListingStatus> statuses =
                List.of(ListingStatus.AWAITING_ASSETS, ListingStatus.PENDING, ListingStatus.REJECTED_CONTENT);
        return PaginationMapper.from(
                store == null
                        ? listingSummaryRepository.forUser(
                                userContext.getCurrentUser().getId(), statuses, pageable)
                        : listingSummaryRepository.forStore(store.getId(), statuses, pageable));
    }

    /**
     * Returns the current user's listings, newest first, optionally restricted to one status.
     *
     * @param size maximum items per page; must be positive
     * @param page zero-based page index; must be non-negative
     * @param status status filter, or null to include all statuses
     * @return listing summaries and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ListingSummaryDto> getListingsForCurrentUser(int size, int page, ListingStatus status) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Store store = userContext.getActiveStore();
        return PaginationMapper.from(
                store == null
                        ? listingSummaryRepository.forUser(
                                userContext.getCurrentUser().getId(),
                                status == null ? List.of() : List.of(status),
                                pageable)
                        : listingSummaryRepository.forStore(
                                store.getId(), status == null ? List.of() : List.of(status), pageable));
    }
}
