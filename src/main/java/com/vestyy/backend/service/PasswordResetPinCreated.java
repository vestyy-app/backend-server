package com.vestyy.backend.service;

import java.util.UUID;

/** Transient email payload; never persisted or logged. */
public record PasswordResetPinCreated(UUID id, UUID userId, String email, String pin, java.time.Instant expiresAt) { }
