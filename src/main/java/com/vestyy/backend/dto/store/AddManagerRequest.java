package com.vestyy.backend.dto.store;

import com.vestyy.backend.entity.permission.PermissionType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Invite a manager or editor; membership is granted only after acceptance. */
public record AddManagerRequest(
        @NotBlank @Email @Size(max = 254) String email, PermissionType type) {
    public AddManagerRequest {
        if (type == null) {
            type = PermissionType.MANAGER;
        }
    }

    @AssertTrue(message = "Only MANAGER permissions may be assigned")
    public boolean isAssignableType() {
        return type == PermissionType.MANAGER;
    }
}
