package com.vestyy.backend.dto.user;

import com.vestyy.backend.entity.user.AccountType;
import java.util.UUID;

public record TourStatusDto(UUID userId, AccountType accountType, boolean regularCompleted, boolean proCompleted) {}
