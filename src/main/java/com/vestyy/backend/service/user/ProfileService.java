package com.vestyy.backend.service.user;

import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.user.UserPreferencesDto;
import com.vestyy.backend.dto.user.UserProfileDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.permission.ResourceType;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.entity.user.UserPreference;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.catalog.CategoryMapper;
import com.vestyy.backend.mapper.user.UserMapper;
import com.vestyy.backend.repository.listing.ListingRepository;
import com.vestyy.backend.repository.permission.PermissionRepository;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.repository.user.UserPreferenceRepository;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.asset.AssetService;
import com.vestyy.backend.service.asset.S3AssetsService;
import com.vestyy.backend.service.catalog.CatalogService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDeleteUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;

/**
 * Service for managing user profiles and preferences. Handles retrieval and updates of user
 * profiles and preferences.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileService {
    private final CatalogService catalogService;
    private final UserRepository userRepository;
    private final AssetService assetService;
    private final UserPreferenceRepository userPreferenceRepository;
    private final UserContext userContext;
    private final UserMapper userMapper;
    private final CategoryMapper categoryMapper;
    private final ListingRepository listingRepository;
    private final StoreRepository storeRepository;
    private final PermissionRepository resourcePermissions;
    private final CognitoIdentityProviderClient cognitoClient;
    private final S3AssetsService s3AssetsService;

    @Value("${cognito.user-pool-id}")
    private String userPoolId;

    /**
     * Retrieves the profile data of the currently authenticated user.
     *
     * @return A {@link UserProfileDto} containing user profile information.
     */
    public UserProfileDto getCurrentUserProfile() {
        User user = userContext.getCurrentUser();
        return userMapper.toDto(user);
    }

    /** Upgrades the current account without creating a store or changing its permissions. */
    @Transactional
    public UserProfileDto upgradeToPro() {
        UUID userId = userContext.getCurrentUser().getId();
        User user = userRepository
                .findForUpdateById(userId)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "User not found"));
        if (user.getAccountType() != AccountType.PRO) {
            user.setAccountType(AccountType.PRO);
            userRepository.save(user);
        }
        return userMapper.toDto(user);
    }

    /**
     * Deletes the authenticated account, its listings and database dependents, and its Cognito
     * identity. No caller-supplied identifier is used. A Cognito failure rolls back database
     * deletion; an already missing identity is safe to retry. Asset cleanup runs only after commit
     * and failures are logged for manual retry.
     */
    @Transactional
    public void deleteCurrentUserProfile() {
        UUID userId = userContext.getCurrentUser().getId();
        User user = userRepository
                .findForUpdateById(userId)
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "User not found"));
        List<UUID> listingIds = new ArrayList<>(listingRepository.findIdsByUserId(userId));
        for (UUID storeId : storeRepository.findIdsByOwnerId(userId)) {
            listingIds.addAll(listingRepository.findIdsByStoreId(storeId));
            resourcePermissions.deleteResourcePermissions(ResourceType.STORE, storeId);
        }
        // Personal listings are removed explicitly; deleting a creator must preserve stores they
        // manage.
        listingRepository.deleteAllById(listingRepository.findIdsByUserId(userId));
        listingRepository.flush();
        userRepository.delete(user);
        userRepository.flush();

        try {
            cognitoClient.adminDeleteUser(AdminDeleteUserRequest.builder()
                    .userPoolId(userPoolId)
                    .username(userId.toString())
                    .build());
        } catch (UserNotFoundException alreadyDeleted) {
            // Recover if Cognito deletion succeeded but a previous database commit failed.
        } catch (SdkException failure) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Could not delete account. Please try again.", failure);
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    s3AssetsService.deleteUserAssets(userId);
                } catch (RuntimeException failure) {
                    log.warn(
                            "Asset cleanup failed for deleted user {} ({})",
                            userId,
                            failure.getClass().getSimpleName());
                }
                for (UUID listingId : listingIds) {
                    try {
                        s3AssetsService.deleteListingAssets(listingId);
                    } catch (RuntimeException failure) {
                        log.warn(
                                "Asset cleanup failed for deleted listing {} ({})",
                                listingId,
                                failure.getClass().getSimpleName());
                    }
                }
            }
        });
    }

    /**
     * Replaces the current user's profile image. Deletes the previous image after commit, or the
     * newly uploaded image after rollback; cleanup failures are logged.
     *
     * @param image non-empty JPEG, PNG or WebP image matching the upload limits
     * @return updated user profile
     * @throws ResponseStatusException if validation fails or image storage is unavailable
     */
    @Transactional
    public UserProfileDto uploadProfileImage(MultipartFile image) {
        User user = userContext.getCurrentUser();
        String previousKey = user.getProfileImageKey();
        String uploadedKey = assetService.uploadUserProfileImage(user.getId(), image);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED && status != STATUS_ROLLED_BACK) {
                    return;
                }
                String obsoleteKey = status == STATUS_COMMITTED ? previousKey : uploadedKey;
                if (obsoleteKey != null) {
                    try {
                        assetService.deleteUserProfileImage(user.getId(), obsoleteKey);
                    } catch (RuntimeException exception) {
                        log.warn("Could not remove obsolete profile image for user {}", user.getId(), exception);
                    }
                }
            }
        });
        user.setProfileImageKey(uploadedKey);
        return userMapper.toDto(userRepository.save(user));
    }

    /**
     * Updates favorite categories and gender preferences for the current user. This implementation
     * replaces all existing preferences with the new set provided. Duplicate categories are
     * ignored; gender can be saved without any selected categories.
     *
     * @param dto The DTO containing the list of category IDs to set as preferences.
     * @throws ResourceNotFoundException if any of the specified categories are not found.
     */
    @Transactional
    public void updatePreferences(UserPreferencesDto dto) {
        User user = userContext.getCurrentUser();

        // Simple strategy: delete existing and add new
        userPreferenceRepository.deleteByUser(user);
        userPreferenceRepository.flush();

        if (dto.getCategoryIds() != null && !dto.getCategoryIds().isEmpty()) {
            dto.getCategoryIds().stream().distinct().forEach(categoryId -> {
                Category category = catalogService.getCategory(categoryId);
                UserPreference preference = UserPreference.builder()
                        .user(user)
                        .category(category)
                        .gender(dto.getGender())
                        .build();
                userPreferenceRepository.save(preference);
            });
        } else if (dto.getGender() != null) {
            UserPreference preference = UserPreference.builder()
                    .user(user)
                    .category(null)
                    .gender(dto.getGender())
                    .build();
            userPreferenceRepository.save(preference);
        }
    }

    /**
     * Retrieves favorite categories and gender preferences for the current user.
     *
     * @return preferences with category IDs, category details and gender; empty when none are
     *     saved.
     */
    public UserPreferencesDto getUserPreferences() {
        User user = userContext.getCurrentUser();
        List<UserPreference> prefs = userPreferenceRepository.findByUser(user);

        UserPreferencesDto dto = new UserPreferencesDto();
        if (!prefs.isEmpty()) {
            UserPreference first = prefs.get(0);
            dto.setGender(first.getGender());

            List<Category> categories = prefs.stream()
                    .map(UserPreference::getCategory)
                    .filter(Objects::nonNull)
                    .toList();

            dto.setCategoryIds(categories.stream().map(Category::getId).toList());
            dto.setCategories(categories.stream().map(categoryMapper::toDto).toList());
        }
        return dto;
    }

    /**
     * Updates the profile information of the currently authenticated user.
     *
     * @param dto The DTO containing the updated profile information.
     * @return The updated user profile DTO.
     */
    @Transactional
    public UserProfileDto updateProfile(UserProfileDto dto) {
        User user = userContext.getCurrentUser();
        userMapper.updateUserFromDto(dto, user);

        if (dto.getCityId() != null) {
            City city = catalogService.getCity(dto.getCityId());
            user.setCity(city);
        } else if (dto.isCityIdProvided()) {
            user.setCity(null);
        }

        user = userRepository.save(user);
        return userMapper.toDto(user);
    }
}
