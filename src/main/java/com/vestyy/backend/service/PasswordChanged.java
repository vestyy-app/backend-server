package com.vestyy.backend.service;

import java.util.UUID;

public record PasswordChanged(UUID userId, String email, UUID resetId) { }
