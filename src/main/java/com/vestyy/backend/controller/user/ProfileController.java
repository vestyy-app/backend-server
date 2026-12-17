package com.vestyy.backend.controller.user;

import com.vestyy.backend.dto.user.UserPreferencesDto;
import com.vestyy.backend.dto.user.UserProfileDto;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.service.user.ProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST controller for managing user profiles. Provides endpoints for retrieving the current user
 * profile and managing preferences.
 */
@AuthRequired(storeRequired = false)
@RestController
@RequestMapping("/api/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;

    /**
     * Endpoint to retrieve the profile of the currently authenticated user.
     *
     * @return A response entity containing the user profile DTO.
     */
    @GetMapping
    public ResponseEntity<UserProfileDto> getProfile() {
        return ResponseEntity.ok(profileService.getCurrentUserProfile());
    }

    @PostMapping("/upgrade-to-pro")
    public ResponseEntity<UserProfileDto> upgradeToPro() {
        return ResponseEntity.ok(profileService.upgradeToPro());
    }

    /** Deletes only the authenticated user's account and its dependent data. */
    @DeleteMapping
    public ResponseEntity<Void> deleteProfile() {
        profileService.deleteCurrentUserProfile();
        return ResponseEntity.noContent().build();
    }

    /**
     * Endpoint to update the profile of the currently authenticated user.
     *
     * @param dto The DTO containing the updated profile information.
     * @return A response entity containing the updated user profile DTO.
     */
    @PutMapping
    public ResponseEntity<UserProfileDto> updateProfile(@RequestBody UserProfileDto dto) {
        return ResponseEntity.ok(profileService.updateProfile(dto));
    }

    @PostMapping(path = "/image", consumes = "multipart/form-data")
    public ResponseEntity<UserProfileDto> uploadImage(@RequestParam("image") MultipartFile image) {
        return ResponseEntity.ok(profileService.uploadProfileImage(image));
    }

    /**
     * Endpoint to update user preferences.
     *
     * @param dto The DTO containing the new preferences.
     * @return A response entity with a success status.
     */
    @PostMapping("/preferences")
    public ResponseEntity<Void> updatePreferences(@RequestBody UserPreferencesDto dto) {
        profileService.updatePreferences(dto);
        return ResponseEntity.ok().build();
    }

    /**
     * Endpoint to retrieve user preferences.
     *
     * @return A response entity containing the user preferences DTO.
     */
    @GetMapping("/preferences")
    public ResponseEntity<UserPreferencesDto> getPreferences() {
        return ResponseEntity.ok(profileService.getUserPreferences());
    }
}
