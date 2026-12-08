package com.vestyy.backend.event.auth;

import java.util.UUID;

public record PasswordChanged(UUID userId, String email, UUID resetId) { }
