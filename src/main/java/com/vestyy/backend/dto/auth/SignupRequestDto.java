package com.vestyy.backend.dto.auth;

import com.vestyy.backend.entity.user.AccountType;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.Data;

@Data
public class SignupRequestDto {
    private UUID cityId;
    private AccountType accountType = AccountType.REGULAR;

    @Pattern(regexp = "FEMALE|MALE")
    private String gender;

    @NotBlank
    private String firstName;

    @NotBlank
    private String lastName;

    @NotBlank
    @Email
    private String email;

    @NotBlank
    private String password;
}
