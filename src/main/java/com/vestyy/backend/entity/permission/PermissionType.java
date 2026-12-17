package com.vestyy.backend.entity.permission;

import com.vestyy.backend.entity.store.StoreCapability;

public enum PermissionType {
    OWNER,
    MANAGER;

    public boolean allows(StoreCapability capability) {
        return switch (this) {
            case OWNER -> true;
            case MANAGER -> capability != StoreCapability.DELETE_STORE && capability != StoreCapability.MANAGE_STORE;
        };
    }
}
