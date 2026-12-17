package com.vestyy.backend.dto.store;

import com.vestyy.backend.entity.permission.PermissionType;
import java.time.Instant;
import java.util.UUID;

public record StoreAccessDto(
        UUID id,
        UUID ownerId,
        String slug,
        String shopName,
        boolean includeLocation,
        String city,
        String address,
        String profileImageKey,
        String coverImageKey,
        Instant createdAt,
        PermissionType role) {}
