package com.vestyy.backend.dto.listing;

import com.vestyy.backend.entity.user.AccountType;
import java.time.Instant;
import java.util.UUID;

/** Public seller identity: store identity for a store listing, user identity otherwise. */
public record SellerDto(
        UUID id,
        AccountType accountType,
        String slug,
        String name,
        Instant joinedDate,
        String location,
        String profileImageKey) {}
