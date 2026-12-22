package com.vestyy.backend.dto.chat;

import java.time.Instant;
import java.util.UUID;

public record ChatDto(
        UUID id,
        UUID offerId,
        UUID listingId,
        String listingTitle,
        UUID listingCoverAssetKey,
        UUID ownerId,
        String ownerName,
        UUID buyerId,
        String buyerName,
        String buyerProfileImageKey,
        Instant createdAt,
        MessageDto lastMessage,
        UUID storeId) {}
