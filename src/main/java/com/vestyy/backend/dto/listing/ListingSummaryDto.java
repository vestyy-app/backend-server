package com.vestyy.backend.dto.listing;

import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.entity.user.AccountType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Fields displayed by listing cards; detail and mutation responses use ListingDto. */
@Getter
@RequiredArgsConstructor
public class ListingSummaryDto {
    private final UUID id;
    private final String title;
    private final BigDecimal price;
    private final Condition condition;
    private final ListingStatus status;
    private final UUID userId;
    private final String sellerSlug;
    private final String sellerFirstName;
    private final String sellerLastName;
    private final String sellerProfileImageKey;
    private final UUID coverAssetKey;
    private final Instant createdAt;
    private final String categoryCode;
    private UUID storeId;
    private boolean liked;
    private String sellerName;
    private Instant sellerJoinedDate;
    private String sellerLocation;

    /** Scalar projection constructor: no entity hydration or per-card seller queries. */
    public ListingSummaryDto(
            UUID id,
            String title,
            BigDecimal price,
            Condition condition,
            ListingStatus status,
            UUID userId,
            String sellerSlug,
            String sellerFirstName,
            String sellerLastName,
            String sellerProfileImageKey,
            UUID coverAssetKey,
            Instant createdAt,
            String categoryCode,
            UUID storeId,
            String sellerName,
            Instant sellerJoinedDate,
            String address) {
        this(
                id,
                title,
                price,
                condition,
                status,
                userId,
                sellerSlug,
                sellerFirstName,
                sellerLastName,
                sellerProfileImageKey,
                coverAssetKey,
                createdAt,
                categoryCode);
        this.storeId = storeId;
        this.sellerName = sellerName;
        this.sellerJoinedDate = sellerJoinedDate;
        this.sellerLocation = storeId != null ? address : null;
    }

    public ListingSummaryDto(
            UUID id,
            String title,
            BigDecimal price,
            Condition condition,
            ListingStatus status,
            UUID userId,
            String sellerSlug,
            String sellerFirstName,
            String sellerLastName,
            String sellerProfileImageKey,
            UUID coverAssetKey,
            Instant createdAt,
            String categoryCode,
            UUID storeId,
            String sellerName,
            Instant sellerJoinedDate,
            String address,
            boolean liked) {
        this(
                id,
                title,
                price,
                condition,
                status,
                userId,
                sellerSlug,
                sellerFirstName,
                sellerLastName,
                sellerProfileImageKey,
                coverAssetKey,
                createdAt,
                categoryCode,
                storeId,
                sellerName,
                sellerJoinedDate,
                address);
        this.liked = liked;
    }

    public SellerDto getSeller() {
        return new SellerDto(
                storeId != null ? storeId : userId,
                storeId != null ? AccountType.PRO : AccountType.REGULAR,
                sellerSlug,
                sellerName,
                sellerJoinedDate,
                sellerLocation,
                sellerProfileImageKey);
    }

    private final List<String> colors = new ArrayList<>();
    private final List<String> cityNames = new ArrayList<>();
    private final List<String> sizeNames = new ArrayList<>();
}
