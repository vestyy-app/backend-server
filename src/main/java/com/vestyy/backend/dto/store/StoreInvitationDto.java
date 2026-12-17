package com.vestyy.backend.dto.store;

import java.time.Instant;
import java.util.UUID;

public record StoreInvitationDto(
        UUID id,
        UUID storeId,
        String storeName,
        String storeSlug,
        UUID inviterId,
        String inviterName,
        String inviterProfileImageKey,
        String email,
        UUID userId,
        String name,
        String profileImageKey,
        String role,
        String status,
        Instant createdAt,
        Instant respondedAt) {}
