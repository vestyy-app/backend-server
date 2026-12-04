package com.vestyy.backend.dto;

import jakarta.validation.constraints.*;

public record ResendPinRequestDto(@NotBlank @Email String email) { }
