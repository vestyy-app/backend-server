package com.vestyy.backend.dto.store;

import com.vestyy.backend.entity.permission.PermissionType;
import jakarta.validation.constraints.*;

public record UpdateStoreMemberRequest(@NotNull PermissionType type) {
    @AssertTrue(message = "Choose MANAGER")
    public boolean isAssignableType() {
        return type == PermissionType.MANAGER;
    }
}
