package com.vestyy.backend.service;

import java.util.UUID;

/** Transient mail payload; never persisted or logged. */
public record VerificationPinCreated(UUID id, UUID userId, String email, String pin, java.time.Instant expiresAt) { }
