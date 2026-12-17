package com.vestyy.backend.dto.store;

import java.util.UUID;

public record StoreMemberDto(UUID userId, String name, String email, String role, String profileImageKey) {}
