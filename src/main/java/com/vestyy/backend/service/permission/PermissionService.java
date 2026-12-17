package com.vestyy.backend.service.permission;

import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.permission.Permission;
import com.vestyy.backend.entity.permission.PermissionType;
import com.vestyy.backend.entity.permission.ResourceType;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.store.StoreActivity;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.permission.PermissionRepository;
import com.vestyy.backend.repository.store.StoreActivityRepository;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.security.auth.UserContext;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Permissions are scoped to a store; Pro status only controls store creation. */
@Service
@RequiredArgsConstructor
public class PermissionService {
    private final UserContext userContext;
    private final StoreRepository stores;
    private final StoreActivityRepository activity;
    private final PermissionRepository resourcePermissions;

    /** Called inside the mutation transaction so failed actions leave no activity record. */
    public void record(Store store, String action, UUID targetId) {
        if (store == null) {
            return;
        }
        StoreActivity event = new StoreActivity();
        event.setStoreId(store.getId());
        event.setActorId(userContext.getCurrentUser().getId());
        event.setAction(action);
        event.setTargetId(targetId);
        activity.save(event);
    }

    public PermissionType role(Store store, User user) {
        if (store.getOwner().getId().equals(user.getId())) {
            return PermissionType.OWNER;
        }
        return resourcePermissions
                .findByResourceTypeAndResourceIdAndUserId(ResourceType.STORE, store.getId(), user.getId())
                .filter(grant -> grant.getType() == PermissionType.MANAGER)
                .map(Permission::getType)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Store access denied"));
    }

    public boolean canManageStore(Store store, User user, StoreCapability capability) {
        return role(store, user).allows(capability);
    }

    public boolean canManageOffers(Listing listing, User user) {
        if (listing.getStore() == null) {
            return canManageListing(listing, user);
        }
        Store selected = userContext.getActiveStore();
        return selected != null
                && selected.getId().equals(listing.getStore().getId())
                && canManageStore(selected, user, StoreCapability.MANAGE_CONVERSATIONS);
    }

    public Store requireStoreOwner(UUID id) {
        return stores.findByIdAndOwnerId(id, userContext.getCurrentUser().getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Store ownership required"));
    }

    public Store requireStore(UUID id, StoreCapability permission) {
        User user = userContext.getCurrentUser();
        Store store = stores.findAccessible(id, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Store access denied"));
        if (!role(store, user).allows(permission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Store permission denied");
        }
        return store;
    }

    /**
     * Personal listings require their owner; store listings require the matching selected store and
     * permission.
     */
    public boolean canManageListing(Listing listing, User user) {
        Store activeStore = userContext.getActiveStore();
        if (listing.getStore() == null) {
            return activeStore == null && listing.getOwner().getId().equals(user.getId());
        }
        return activeStore != null
                && activeStore.getId().equals(listing.getStore().getId())
                && stores.findAccessible(activeStore.getId(), user.getId())
                        .map(store -> {
                            PermissionType type = role(store, user);
                            return type.allows(StoreCapability.MANAGE_LISTINGS);
                        })
                        .orElse(false);
    }
}
