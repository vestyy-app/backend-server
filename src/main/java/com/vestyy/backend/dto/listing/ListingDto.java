package com.vestyy.backend.dto.listing;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.vestio.common.entity.enums.Condition;
import com.vestio.common.entity.enums.ContactType;
import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.validation.listing.DistinctColors;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor(onConstructor_ = @JsonCreator)
@AllArgsConstructor
public class ListingDto {
    private UUID id;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private boolean liked;

    @NotBlank(message = "Title is required")
    private String title;

    private String description;

    @NotNull(message = "Price is required")
    @Positive(message = "Price must be positive")
    private BigDecimal price;

    private String gender;

    private UUID brandId;

    @DistinctColors
    private List<String> colors;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private List<UUID> assetKeys;

    private List<@NotNull ContactType> contactTypes;

    @NotNull(message = "Condition is required")
    private Condition condition;

    private ListingStatus status;

    @NotNull(message = "Quantity is required")
    @Positive(message = "Quantity must be positive")
    private Integer quantity;

    @NotEmpty(message = "At least one city is required")
    private List<UUID> cityIds;

    @NotNull(message = "Category ID is required")
    private UUID categoryId;

    private String categoryCode;
    private String categorySlug;
    private List<UUID> sizeIds;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    /**
     * Personal seller or the user who created a store listing; storeId determines store identity.
     */
    private UUID userId;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private UUID storeId;

    private String sellerName;
    private Instant sellerJoinedDate;
    private String sellerLocation;
    private SellerDto seller;
    private String sellerSlug;
    private String sellerFirstName;
    private String sellerLastName;
    private String sellerProfileImageKey;
    private Instant createdAt;
    private List<String> cityNames;
    private List<String> sizeNames;
}
