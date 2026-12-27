package com.vestyy.backend.service.offer;

import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.entity.enums.OfferStatus;
import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceAlreadyExistsException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestio.common.error.UnauthorizedException;
import com.vestio.common.event.payload.OfferAcceptedNotificationPayload;
import com.vestio.common.event.payload.OfferRefusedNotificationPayload;
import com.vestio.common.event.payload.OfferSentNotificationPayload;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.offer.CreateOfferRequest;
import com.vestyy.backend.dto.offer.OfferDto;
import com.vestyy.backend.dto.offer.OfferSummaryDto;
import com.vestyy.backend.entity.chat.Chat;
import com.vestyy.backend.entity.chat.Message;
import com.vestyy.backend.entity.chat.SystemMessageType;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.offer.Offer;
import com.vestyy.backend.entity.permission.PermissionType;
import com.vestyy.backend.entity.permission.ResourceType;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.repository.chat.ChatRepository;
import com.vestyy.backend.repository.chat.MessageRepository;
import com.vestyy.backend.repository.listing.ListingRepository;
import com.vestyy.backend.repository.offer.OfferRepository;
import com.vestyy.backend.repository.permission.PermissionRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.chat.ChatMessageEvents;
import com.vestyy.backend.service.notification.NotificationService;
import com.vestyy.backend.service.permission.PermissionService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class OfferService {

    private final ListingRepository listingRepository;
    private final OfferRepository offerRepository;
    private final UserContext userContext;
    private final PermissionService permissionService;
    private final NotificationService notificationService;
    private final ChatRepository chatRepository;
    private final MessageRepository messageRepository;
    private final ObjectMapper objectMapper;
    private final ChatMessageEvents chatMessageEvents;
    private final PermissionRepository resourcePermissions;

    @Value("${app.currency:MAD}")
    private String currency;

    /**
     * Returns offers sent by the current user, newest first.
     *
     * @param page zero-based page index; must be non-negative
     * @param size maximum items per page; must be positive
     * @return offer and listing summaries with pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<OfferSummaryDto> getSentOffers(int page, int size) {
        return offerSummaries(
                offerRepository.findSentSummaries(userContext.getCurrentUser().getId(), PageRequest.of(page, size)));
    }

    /**
     * Returns offers received on the current user's listings, newest first.
     *
     * @param page zero-based page index; must be non-negative
     * @param size maximum items per page; must be positive
     * @return offer and listing summaries with pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<OfferSummaryDto> getReceivedOffers(int page, int size) {
        Store store = userContext.getActiveStore();
        if (store != null) {
            permissionService.requireStore(store.getId(), StoreCapability.MANAGE_CONVERSATIONS);
        }
        Page<OfferSummaryDto> offers = store == null
                ? offerRepository.findPersonalReceivedSummaries(
                        userContext.getCurrentUser().getId(), PageRequest.of(page, size))
                : offerRepository.findStoreReceivedSummaries(store.getId(), PageRequest.of(page, size));
        return offerSummaries(offers);
    }

    /**
     * Creates a buyer's offer and notifies the listing owner. Locks the listing to serialize offer
     * creation with listing changes; delivery options must be distinct and offered by the listing.
     *
     * @param listingId target listing ID
     * @param request offer price, delivery options and optional message
     * @return created offer
     * @throws ResourceNotFoundException if the listing does not exist
     * @throws BadRequestException if the buyer owns the listing or delivery options are invalid
     * @throws ResourceAlreadyExistsException if this buyer already has an offer on the listing
     */
    @Transactional
    public OfferDto createOffer(UUID listingId, CreateOfferRequest request) {
        User buyer = userContext.getCurrentUser();
        Listing listing = listingRepository
                .findForUpdateById(listingId)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));
        requireAvailableListing(listing);

        if (listing.getOwner().getId().equals(buyer.getId())
                || (listing.getStore() != null
                        && resourcePermissions.existsByResourceTypeAndResourceIdAndUserId(
                                ResourceType.STORE, listing.getStore().getId(), buyer.getId()))) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_CANNOT_OFFER_ON_OWN_LISTING, "You cannot make an offer on your own listing");
        }

        if (offerRepository.existsByUserIdAndListingIdAndStatusIn(
                buyer.getId(), listingId, List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED))) {
            throw new ResourceAlreadyExistsException(
                    ApiErrorCode.ERR_OFFER_ALREADY_EXISTS, "You already have an active offer on this listing");
        }

        Offer offer = new Offer();
        offer.setUser(buyer);
        offer.setListing(listing);
        applyOfferDetails(offer, request);
        Offer saved = offerRepository.saveAndFlush(offer);
        String senderName = fullName(buyer);
        OfferSentNotificationPayload payload = new OfferSentNotificationPayload(
                saved.getId(), saved.getPrice(), buyer.getId(), senderName, listing.getTitle());
        notificationService.notifyUser(
                listing.getOwner().getId(), NotificationType.OFFER_SENT, payload, listing.getId());
        if (listing.getStore() != null) {
            resourcePermissions
                    .findAllByResourceTypeAndResourceId(
                            ResourceType.STORE, listing.getStore().getId())
                    .stream()
                    .filter(grant -> grant.getType() == PermissionType.MANAGER)
                    .forEach(m -> notificationService.notifyUser(
                            m.getUser().getId(), NotificationType.OFFER_SENT, payload, listing.getId()));
        }
        return toOfferDto(saved);
    }

    /**
     * Updates a pending offer belonging to the current buyer.
     *
     * @param listingId listing containing the offer
     * @param offerId offer ID
     * @param request replacement price, delivery options and optional message
     * @return updated offer
     * @throws ResourceNotFoundException if the listing or its offer does not exist
     * @throws UnauthorizedException if the current user is not the buyer
     * @throws BadRequestException if the offer is no longer pending or delivery options are invalid
     */
    @Transactional
    public OfferDto updateOffer(UUID listingId, UUID offerId, CreateOfferRequest request) {
        Offer offer = findPendingOfferForBuyer(listingId, offerId);
        requireAvailableListing(offer.getListing());
        applyOfferDetails(offer, request);
        return toOfferDto(offer);
    }

    /**
     * Deletes a pending offer belonging to the current buyer.
     *
     * @param listingId listing containing the offer
     * @param offerId offer ID
     * @throws ResourceNotFoundException if the listing or its offer does not exist
     * @throws UnauthorizedException if the current user is not the buyer
     * @throws BadRequestException if the offer is no longer pending
     */
    @Transactional
    public void deleteOffer(UUID listingId, UUID offerId) {
        offerRepository.delete(findPendingOfferForBuyer(listingId, offerId));
    }

    /**
     * Accepts a pending offer as the listing owner, creates or reuses its chat, and records an
     * acceptance message and buyer notification. Repeated acceptance returns the existing accepted
     * offer without duplicating those effects. Notification dispatch failure rolls back the
     * database changes; chat message events are dispatched after commit.
     *
     * @param listingId listing containing the offer
     * @param offerId offer to accept
     * @return accepted offer
     * @throws ResourceNotFoundException if the listing or its offer does not exist
     * @throws UnauthorizedException if the current user is not the listing owner
     * @throws BadRequestException if the offer is neither pending nor already accepted
     */
    @Transactional
    public OfferDto acceptOffer(UUID listingId, UUID offerId) {
        User currentUser = userContext.getCurrentUser();
        Offer offer = findOfferForUpdate(listingId, offerId);
        if (!permissionService.canManageOffers(offer.getListing(), currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Store permission required to accept this offer");
        }
        Listing listing = offer.getListing();
        requireAvailableListing(listing);
        // The listing lock serializes acceptance and buyer edits, including concurrent retries.
        if (offer.getStatus() == OfferStatus.ACCEPTED) {
            return toOfferDto(offer);
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new BadRequestException(ApiErrorCode.ERR_OFFER_NOT_PENDING, "Only pending offers can be accepted");
        }

        User buyer = offer.getUser();
        Chat chat = chatRepository.findByOffer_Id(offerId).orElseGet(() -> {
            Chat created = new Chat();
            created.setOffer(offer);
            created.setListing(listing);
            created.setOwner(listing.getOwner());
            created.setBuyer(buyer);
            return chatRepository.saveAndFlush(created);
        });
        OfferAcceptedNotificationPayload payload = new OfferAcceptedNotificationPayload(
                offer.getId(),
                chat.getId(),
                offer.getPrice(),
                currency,
                (listing.getStore() == null
                        ? fullName(listing.getOwner())
                        : listing.getStore().getShopName()),
                fullName(buyer),
                listing.getTitle());
        Message message = new Message();
        message.setChat(chat);
        message.setSystem(true);
        message.setSystemType(SystemMessageType.OFFER_ACCEPTED);
        message.setParams(payload.toMap(objectMapper));
        Message savedMessage = messageRepository.saveAndFlush(message);
        chatMessageEvents.publish(savedMessage);
        permissionService.record(listing.getStore(), "OFFER_ACCEPTED", offerId);
        offer.setStatus(OfferStatus.ACCEPTED);
        // Flush/publish last so a send failure rolls back the acceptance, chat and message
        // together.
        notificationService.notifyUser(buyer.getId(), NotificationType.OFFER_ACCEPTED, payload, listingId);
        return toOfferDto(offer);
    }

    /**
     * Refuses a pending offer and notifies its buyer. Repeated refusal returns the already refused
     * offer without another notification. Publication failure rolls back the refusal.
     *
     * @param listingId listing containing the offer
     * @param offerId offer to refuse
     * @return refused offer
     * @throws ResourceNotFoundException if the listing or its offer does not exist
     * @throws UnauthorizedException if the current user is not the listing owner
     * @throws BadRequestException if the offer is neither pending nor already refused
     */
    @Transactional
    public OfferDto refuseOffer(UUID listingId, UUID offerId) {
        User currentUser = userContext.getCurrentUser();
        Offer offer = findOfferForUpdate(listingId, offerId);
        if (!permissionService.canManageOffers(offer.getListing(), currentUser)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Store permission required to refuse this offer");
        }
        if (offer.getStatus() == OfferStatus.REFUSED) {
            return toOfferDto(offer);
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new BadRequestException(ApiErrorCode.ERR_OFFER_NOT_PENDING, "Only pending offers can be refused");
        }
        permissionService.record(offer.getListing().getStore(), "OFFER_REFUSED", offerId);
        offer.setStatus(OfferStatus.REFUSED);
        Listing listing = offer.getListing();
        OfferRefusedNotificationPayload payload = new OfferRefusedNotificationPayload(
                offer.getId(),
                offer.getPrice(),
                currency,
                listing.getStore() == null
                        ? fullName(listing.getOwner())
                        : listing.getStore().getShopName(),
                listing.getTitle());
        notificationService.notifyUser(offer.getUser().getId(), NotificationType.OFFER_REFUSED, payload, listingId);
        return toOfferDto(offer);
    }

    private void requireAvailableListing(Listing listing) {
        if (listing.getStatus() != ListingStatus.AVAILABLE) {
            throw new BadRequestException(ApiErrorCode.ERR_LISTING_NOT_AVAILABLE, "Listing is not available");
        }
    }

    private String fullName(User user) {
        return Stream.of(user.getFirstName(), user.getLastName())
                .filter(name -> name != null && !name.isBlank())
                .map(String::strip)
                .collect(Collectors.joining(" "));
    }

    private Offer findOfferForUpdate(UUID listingId, UUID offerId) {
        listingRepository
                .findForUpdateById(listingId)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Listing not found"));
        return offerRepository
                .findByIdAndListingId(offerId, listingId)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Offer not found"));
    }

    private Offer findPendingOfferForBuyer(UUID listingId, UUID offerId) {
        User currentUser = userContext.getCurrentUser();
        Offer offer = findOfferForUpdate(listingId, offerId);
        if (!offer.getUser().getId().equals(currentUser.getId())) {
            throw new UnauthorizedException(ApiErrorCode.ERR_UNAUTHORIZED, "Only the buyer can change this offer");
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new BadRequestException(ApiErrorCode.ERR_OFFER_NOT_PENDING, "Only pending offers can be changed");
        }
        return offer;
    }

    private void applyOfferDetails(Offer offer, CreateOfferRequest request) {
        List<ContactType> deliveryTypes = request.deliveryTypes();
        List<ContactType> listingTypes = offer.getListing().getContactTypes();
        if (deliveryTypes == null
                || deliveryTypes.isEmpty()
                || new HashSet<>(deliveryTypes).size() != deliveryTypes.size()
                || deliveryTypes.stream()
                        .anyMatch(type -> type == null || listingTypes == null || !listingTypes.contains(type))) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_OFFER_DELIVERY_TYPES,
                    "Choose one or more distinct delivery options offered by this listing");
        }
        offer.setPrice(request.price());
        offer.setDeliveryTypes(deliveryTypes.stream().map(ContactType::name).toArray(String[]::new));
        offer.setMessage(request.message());
    }

    private OfferDto toOfferDto(Offer offer) {
        List<ContactType> deliveryTypes = Arrays.stream(offer.getDeliveryTypes())
                .map(ContactType::valueOf)
                .toList();
        return new OfferDto(
                offer.getId(),
                offer.getUser().getId(),
                offer.getListing().getId(),
                offer.getPrice(),
                deliveryTypes,
                offer.getMessage(),
                offer.getStatus(),
                offer.getCreatedAt());
    }

    private PaginatedResult<OfferSummaryDto> offerSummaries(Page<OfferSummaryDto> offers) {
        if (offers.isEmpty()) return PaginationMapper.from(offers);
        List<UUID> listingIds = offers.stream()
                .map(summary -> summary.offer().listingId())
                .distinct()
                .toList();
        Map<UUID, List<ContactType>> deliveryTypes = new HashMap<>();
        for (OfferRepository.ListingDeliveryType value : offerRepository.findListingDeliveryTypes(listingIds)) {
            deliveryTypes
                    .computeIfAbsent(value.getListingId(), ignored -> new ArrayList<>())
                    .add(value.getContactType());
        }
        return PaginationMapper.from(offers.map(summary -> summary.withListingDeliveryTypes(
                deliveryTypes.getOrDefault(summary.offer().listingId(), List.of()))));
    }

    /**
     * Prevents removing a listing delivery option referenced by any existing offer.
     *
     * @param listing listing being edited
     * @param contactTypes proposed options; null is treated as an empty list
     * @throws BadRequestException if an existing offer uses a removed option
     */
    public void validateListingContactTypes(Listing listing, List<ContactType> contactTypes) {
        List<ContactType> proposedTypes = contactTypes == null ? List.of() : contactTypes;
        if (listing.getContactTypes() != null && !proposedTypes.containsAll(listing.getContactTypes())) {
            Set<String> proposedNames =
                    proposedTypes.stream().map(ContactType::name).collect(Collectors.toSet());
            boolean hasAffectedOffers = offerRepository.findByListingId(listing.getId()).stream()
                    .flatMap(offer -> Arrays.stream(offer.getDeliveryTypes()))
                    .anyMatch(type -> !proposedNames.contains(type));
            if (hasAffectedOffers) {
                throw new BadRequestException(
                        ApiErrorCode.ERR_LISTING_DELIVERY_TYPE_IN_USE,
                        "A delivery option used by an existing offer cannot be removed");
            }
        }
    }
}
