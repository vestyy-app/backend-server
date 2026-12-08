package com.vestyy.backend.dto.auth;

import jakarta.validation.constraints.*;

public record ResendPinRequestDto(@NotBlank @Email String email) { }
