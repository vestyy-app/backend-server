package com.vestyy.backend.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequestDto(
        @NotBlank @Email String email,
        @NotBlank @Pattern(regexp = "[0-9]{6}") String pin,

        @NotBlank
        @Size(min = 8, max = 256, message = "Use at least 8 characters")
        String newPassword) {}
