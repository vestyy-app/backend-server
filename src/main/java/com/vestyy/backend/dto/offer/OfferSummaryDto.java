package com.vestyy.backend.dto.offer;

import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestio.common.entity.enums.OfferStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record OfferSummaryDto(
        OfferDto offer,
        String listingTitle,
        ListingStatus listingStatus,
        List<ContactType> listingDeliveryTypes,
        UUID listingCoverAssetKey,
        String senderName,
        String senderProfileImageKey) {
    /** Builds the API summary directly from scalar query fields; listing delivery options are batched separately. */
    public OfferSummaryDto(
            UUID id,
            UUID userId,
            UUID listingId,
            BigDecimal price,
            String[] deliveryTypes,
            String message,
            OfferStatus status,
            Instant createdAt,
            String listingTitle,
            ListingStatus listingStatus,
            UUID cover,
            String firstName,
            String lastName,
            String profileImageKey) {
        this(
                new OfferDto(
                        id,
                        userId,
                        listingId,
                        price,
                        Arrays.stream(deliveryTypes).map(ContactType::valueOf).toList(),
                        message,
                        status,
                        createdAt),
                listingTitle,
                listingStatus,
                List.of(),
                cover,
                Stream.of(firstName, lastName)
                        .filter(part -> part != null && !part.isBlank())
                        .map(String::strip)
                        .collect(Collectors.joining(" ")),
                profileImageKey);
    }

    public OfferSummaryDto withListingDeliveryTypes(List<ContactType> deliveryTypes) {
        return new OfferSummaryDto(
                offer,
                listingTitle,
                listingStatus,
                deliveryTypes,
                listingCoverAssetKey,
                senderName,
                senderProfileImageKey);
    }
}
