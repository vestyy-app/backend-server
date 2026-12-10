package com.vestyy.backend.dto.user;

import java.time.Instant;
import java.util.UUID;

/** Public seller identity only; contact and account details stay private. */
public record PublicUserProfileDto(
        UUID id,
        String slug,
        String firstName,
        String lastName,
        String profileImageKey,
        String city,
        Instant joinedAt
) { }
