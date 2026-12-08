package com.vestyy.backend.event.auth;

import java.time.Instant;
import java.util.UUID;

/** Transient mail payload; never persisted or logged. */
public record VerificationPinCreated(UUID id, UUID userId, String email, String pin, Instant expiresAt) { }
