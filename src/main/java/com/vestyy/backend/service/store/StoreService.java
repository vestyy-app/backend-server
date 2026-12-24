package com.vestyy.backend.service.store;

import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestio.common.event.payload.StoreMemberRemovedNotificationPayload;
import com.vestyy.backend.dto.store.*;
import com.vestyy.backend.entity.permission.Permission;
import com.vestyy.backend.entity.permission.PermissionType;
import com.vestyy.backend.entity.permission.ResourceType;
import com.vestyy.backend.entity.store.*;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.repository.listing.ListingRepository;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.repository.permission.PermissionRepository;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.asset.AssetService;
import com.vestyy.backend.service.notification.NotificationService;
import com.vestyy.backend.service.permission.PermissionService;
import com.vestyy.backend.service.user.UserSlugs;
import java.time.DayOfWeek;
import java.util.*;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Slf4j
public class StoreService {
    private final AssetService assets;
    private final StoreRepository stores;
    private final UserRepository users;
    private final UserContext context;
    private final PermissionService permissions;
    private final PermissionRepository resourcePermissions;
    private final NotificationRepository notifications;
    private final NotificationService notificationService;
    private final ListingRepository listings;

    @Transactional
    public StoreDto create(StoreRequestDto request) {
        User owner = users.findForUpdateById(context.getCurrentUser().getId()).orElseThrow();
        users.lockSlugAllocation();
        String base = UserSlugs.base(request.getShopName(), null);
        if ("new".equals(base) || "invitations".equals(base)) base += "-store";
        String slug = base;
        for (int suffix = 2; stores.existsBySlug(slug); suffix++) {
            slug = base + "-" + suffix;
        }
        Store store = Store.builder().owner(owner).slug(slug).build();
        apply(request, store);
        Store saved = stores.saveAndFlush(store);
        grant(saved, owner, PermissionType.OWNER);
        permissions.record(saved, "STORE_SAVED", saved.getId());
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public StoreDto current() {
        return toDto(context.getActiveStore());
    }

    @Transactional(readOnly = true)
    public StoreAccessDto currentAccess() {
        Store store = context.getActiveStore();
        return accessDto(store, context.getCurrentUser());
    }

    private StoreAccessDto accessDto(Store s, User user) {
        return new StoreAccessDto(
                s.getId(),
                s.getOwner().getId(),
                s.getSlug(),
                s.getShopName(),
                s.isIncludeLocation(),
                s.getCity(),
                s.getAddress(),
                s.getProfileImageKey(),
                s.getCoverImageKey(),
                s.getCreatedAt(),
                permissions.role(s, user));
    }

    @Transactional(readOnly = true)
    public List<StoreDto> mine() {
        User user = context.getCurrentUser();
        return stores.findAllAccessible(user.getId()).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public StoreDto settings(UUID id) {
        return toDto(getStore(id));
    }

    @Transactional
    public StoreDto update(UUID id, StoreRequestDto request) {
        Store store = getStore(id);
        // Serialize updates with account changes using the owner row.
        users.findForUpdateById(store.getOwner().getId()).orElseThrow();
        apply(request, store);
        Store saved = stores.saveAndFlush(store);
        permissions.record(saved, "STORE_SAVED", saved.getId());
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public StoreDto bySlug(String slug) {
        return toDto(stores.findBySlug(slug)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Store not found")));
    }

    @Transactional
    public StoreDto uploadImage(UUID id, String kind, MultipartFile image) {
        if (!"profile".equals(kind) && !"cover".equals(kind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown store image type");
        }
        Store store = getStore(id);
        User owner = store.getOwner();
        users.findForUpdateById(owner.getId()).orElseThrow();
        String previousKey = "profile".equals(kind) ? store.getProfileImageKey() : store.getCoverImageKey();
        String uploadedKey = assets.uploadStoreImage(owner.getId(), id, kind, image);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED && status != STATUS_ROLLED_BACK) {
                    return;
                }
                String obsolete = status == STATUS_COMMITTED ? previousKey : uploadedKey;
                if (obsolete != null) {
                    try {
                        assets.deleteStoreImage(owner.getId(), id, obsolete);
                    } catch (RuntimeException failure) {
                        log.warn("Could not remove obsolete store image for {}", id, failure);
                    }
                }
            }
        });
        permissions.record(store, "STORE_IMAGE_UPDATED", store.getId());
        if ("profile".equals(kind)) {
            store.setProfileImageKey(uploadedKey);
        } else {
            store.setCoverImageKey(uploadedKey);
        }
        return toDto(stores.saveAndFlush(store));
    }

    @Transactional(readOnly = true)
    public List<StoreAccessDto> accessible() {
        User user = context.getCurrentUser();
        return stores.findAllAccessible(user.getId()).stream()
                .map(s -> accessDto(s, user))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<StoreMemberDto> members(UUID id) {
        Store store = getStore(id);
        List<StoreMemberDto> result = new ArrayList<>();
        result.add(memberDto(store.getOwner(), "OWNER"));
        resourcePermissions.findAllByResourceTypeAndResourceId(ResourceType.STORE, id).stream()
                .filter(grant -> grant.getType() != PermissionType.OWNER)
                .forEach(grant ->
                        result.add(memberDto(grant.getUser(), grant.getType().name())));
        return result;
    }

    @Transactional
    public StoreMemberDto updateMemberRole(UUID id, UUID userId, PermissionType type) {
        Store store = getStore(id);
        users.findForUpdateById(store.getOwner().getId()).orElseThrow();
        if (userId.equals(store.getOwner().getId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The owner role cannot be changed");
        if (type != PermissionType.MANAGER) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose MANAGER");
        Permission grant = resourcePermissions
                .findByResourceTypeAndResourceIdAndUserId(ResourceType.STORE, id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Member not found"));
        if (grant.getType() != type) {
            grant.setType(type);
            resourcePermissions.saveAndFlush(grant);
            permissions.record(store, "MEMBER_PERMISSION_UPDATED", userId);
        }
        return memberDto(grant.getUser(), grant.getType().name());
    }

    @Transactional
    public void removeManager(UUID id, UUID userId) {
        Store store = getStore(id);
        users.findForUpdateById(store.getOwner().getId()).orElseThrow();
        if (store.getOwner().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The owner cannot be removed");
        }
        resourcePermissions
                .findByResourceTypeAndResourceIdAndUserId(ResourceType.STORE, id, userId)
                .ifPresent(grant -> {
                    resourcePermissions.delete(grant);
                    resourcePermissions.flush();
                    notifications.deleteStoreTeamNotifications(userId, id);
                    permissions.record(store, "MANAGER_REMOVED", userId);
                    notificationService.notifyUser(
                            userId,
                            NotificationType.STORE_MEMBER_REMOVED,
                            new StoreMemberRemovedNotificationPayload(store.getId(), store.getShopName()));
                });
    }

    @Transactional
    public void delete(UUID id) {
        Store store = getStore(id);
        users.findForUpdateById(store.getOwner().getId()).orElseThrow();
        UUID ownerId = store.getOwner().getId();
        String profile = store.getProfileImageKey(), cover = store.getCoverImageKey();
        List<UUID> listingIds = listings.findIdsByStoreId(id);
        permissions.record(store, "STORE_DELETED", id);
        resourcePermissions.deleteResourcePermissions(ResourceType.STORE, id);
        stores.delete(store);
        stores.flush();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (String key : new String[] {profile, cover}) {
                    if (key != null) {
                        try {
                            assets.deleteStoreImage(ownerId, id, key);
                        } catch (RuntimeException failure) {
                            log.warn("Store image cleanup failed for {}", id, failure);
                        }
                    }
                }
                listingIds.forEach(listingId -> {
                    try {
                        assets.deleteListingAssets(listingId);
                    } catch (RuntimeException failure) {
                        log.warn("Listing cleanup failed for {}", listingId, failure);
                    }
                });
            }
        });
    }

    private void grant(Store store, User user, PermissionType type) {
        Permission permission = new Permission();
        permission.setResourceType(ResourceType.STORE);
        permission.setResourceId(store.getId());
        permission.setType(type);
        permission.setUser(user);
        resourcePermissions.saveAndFlush(permission);
    }

    private StoreMemberDto memberDto(User user, String role) {
        return new StoreMemberDto(
                user.getId(),
                user.getFirstName() + " " + user.getLastName(),
                user.getEmail(),
                role,
                user.getProfileImageKey());
    }

    private Store getStore(UUID id) {
        return stores.findById(id)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Store not found"));
    }

    private void apply(StoreRequestDto input, Store store) {
        if (!input.isLocationValid() || !input.isOpeningHoursValid()) {
            throw new BadRequestException(ApiErrorCode.ERR_INVALID_STORE, "Invalid optional store details");
        }
        store.setShopName(input.getShopName().trim());
        store.setDescription(text(input.getDescription()));
        store.setPhone(text(input.getPhone()));
        store.setIncludeLocation(input.isIncludeLocation());
        store.setCity(input.isIncludeLocation() ? text(input.getCity()) : null);
        store.setAddress(input.isIncludeLocation() ? text(input.getAddress()) : null);
        store.setPostalCode(input.isIncludeLocation() ? text(input.getPostalCode()) : null);
        store.setIncludeOpeningHours(input.isIncludeOpeningHours());
        store.getOpeningHours().clear();
        if (input.isIncludeOpeningHours() && input.getOpeningHours() != null) {
            input.getOpeningHours().forEach((day, hours) -> {
                DayOfWeek key;
                try {
                    key = DayOfWeek.valueOf(day.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException | NullPointerException invalidDay) {
                    throw new BadRequestException(ApiErrorCode.ERR_INVALID_STORE, "Invalid weekday");
                }
                if (hours == null || !hours.isValidRange()) {
                    throw new BadRequestException(ApiErrorCode.ERR_INVALID_STORE, "Invalid opening hours");
                }
                if (store.getOpeningHours().containsKey(key)) {
                    throw new BadRequestException(ApiErrorCode.ERR_INVALID_STORE, "Duplicate weekday");
                }
                store.getOpeningHours()
                        .put(
                                key,
                                new OpeningHours(
                                        hours.enabled(),
                                        hours.enabled() ? hours.opensAt() : null,
                                        hours.enabled() ? hours.closesAt() : null));
            });
        }
        store.setInstagram(text(input.getInstagram()));
        store.setFacebook(text(input.getFacebook()));
        store.setTiktok(text(input.getTiktok()));
        store.setWebsite(text(input.getWebsite()));
    }

    private String text(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public StoreDto toDto(Store store) {
        Map<String, OpeningHoursDto> hours = new LinkedHashMap<>();
        if (store.isIncludeOpeningHours()) {
            for (DayOfWeek day : DayOfWeek.values()) {
                OpeningHours value = store.getOpeningHours().get(day);
                hours.put(
                        day.name().toLowerCase(Locale.ROOT),
                        value == null
                                ? new OpeningHoursDto(false, null, null)
                                : new OpeningHoursDto(value.isEnabled(), value.getOpensAt(), value.getClosesAt()));
            }
        }
        return new StoreDto(
                store.getId(),
                store.getOwner().getId(),
                store.getSlug(),
                store.getShopName(),
                store.getDescription(),
                store.getPhone(),
                store.isIncludeLocation(),
                store.getCity(),
                store.getAddress(),
                store.getPostalCode(),
                store.isIncludeOpeningHours(),
                hours,
                store.getInstagram(),
                store.getFacebook(),
                store.getTiktok(),
                store.getWebsite(),
                store.getCreatedAt(),
                store.getProfileImageKey(),
                store.getCoverImageKey());
    }
}
