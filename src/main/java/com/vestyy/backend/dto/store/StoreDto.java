package com.vestyy.backend.dto.store;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record StoreDto(
        UUID id,
        UUID ownerId,
        String slug,
        String shopName,
        String description,
        String phone,
        boolean includeLocation,
        String city,
        String address,
        String postalCode,
        boolean includeOpeningHours,
        Map<String, OpeningHoursDto> openingHours,
        String instagram,
        String facebook,
        String tiktok,
        String website,
        Instant createdAt,
        String profileImageKey,
        String coverImageKey) {}
