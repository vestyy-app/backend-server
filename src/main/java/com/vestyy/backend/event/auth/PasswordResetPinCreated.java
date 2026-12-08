package com.vestyy.backend.event.auth;

import java.time.Instant;
import java.util.UUID;

/** Transient email payload; never persisted or logged. */
public record PasswordResetPinCreated(UUID id, UUID userId, String email, String pin, Instant expiresAt) { }
