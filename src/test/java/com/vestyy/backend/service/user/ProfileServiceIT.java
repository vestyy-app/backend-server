package com.vestyy.backend.service.user;

import com.vestyy.backend.dto.user.UserPreferencesDto;
import com.vestyy.backend.dto.user.UserProfileDto;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.entity.user.UserPreference;
import com.vestyy.backend.http.common.exception.ResourceNotFoundException;
import com.vestyy.backend.service.common.AbstractServiceIT;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Transactional
public class ProfileServiceIT extends AbstractServiceIT {

    @Autowired
    private ProfileService profileService;

    @Test
    public void updatePreferencesShouldSaveNewPreferences() {
        // Given
        UserPreferencesDto dto = new UserPreferencesDto();
        dto.setCategoryIds(List.of(testCategory.getId()));
        dto.setGender("FEMALE");

        // When
        profileService.updatePreferences(dto);

        // Then
        User user = userRepository.findByEmail(TEST_EMAIL).orElseThrow();
        List<UserPreference> preferences = userPreferenceRepository.findByUser(user);
        assertEquals(1, preferences.size());
        UserPreference pref = preferences.get(0);
        assertEquals(testCategory.getId(), pref.getCategory().getId());
        assertEquals("FEMALE", pref.getGender());
    }

    @Test
    void repeatedCategorySelectionsAreSavedOnceAndCanBeReplaced() {
        UserPreferencesDto dto = new UserPreferencesDto();
        dto.setCategoryIds(List.of(testCategory.getId(), testCategory.getId()));
        profileService.updatePreferences(dto);
        userPreferenceRepository.flush();
        assertEquals(1, userPreferenceRepository.findByUser(testUser).size());

        profileService.updatePreferences(dto);
        userPreferenceRepository.flush();
        assertEquals(1, userPreferenceRepository.findByUser(testUser).size());
    }

    @Test
    public void getUserPreferencesShouldReturnAllFields() {
        // Given
        UserPreferencesDto saveDto = new UserPreferencesDto();
        saveDto.setCategoryIds(List.of(testCategory.getId()));
        saveDto.setGender("MALE");
        profileService.updatePreferences(saveDto);

        // When
        UserPreferencesDto result = profileService.getUserPreferences();

        // Then
        assertEquals("MALE", result.getGender());
        assertEquals(1, result.getCategoryIds().size());
        assertEquals(testCategory.getId(), result.getCategoryIds().get(0));
        assertEquals(1, result.getCategories().size());
        assertEquals(testCategory.getName(), result.getCategories().get(0).getName());
    }

    @Test
    public void updatePreferencesShouldReplaceExistingPreferences() {
        // Given
        userPreferenceRepository.save(UserPreference.builder()
                .id(UUID.randomUUID())
                .user(testUser)
                .category(testCategory)
                .build());

        UserPreferencesDto dto = new UserPreferencesDto();
        dto.setCategoryIds(List.of(testCategory.getId()));

        // When
        profileService.updatePreferences(dto);

        // Then
        List<UserPreference> preferences = userPreferenceRepository.findByUser(testUser);
        assertEquals(1, preferences.size());
        assertEquals(testCategory.getId(), preferences.get(0).getCategory().getId());
    }

    @Test
    public void getCurrentUserProfileWhenUserNotFoundShouldThrowException() {
        // Given
        userRepository.deleteAll(); // Remove the default testUser
        SecurityContextHolder.clearContext();
        setupSecurityContext(testUser);

        // When & Then
        assertThrows(ResourceNotFoundException.class, () -> profileService.getCurrentUserProfile());
    }

    @Test
    void savesGenderWithoutCategoriesAndCanClearIt() {
        UserPreferencesDto genderOnly = new UserPreferencesDto();
        genderOnly.setCategoryIds(List.of());
        genderOnly.setGender("FEMALE");

        profileService.updatePreferences(genderOnly);

        UserPreferencesDto saved = profileService.getUserPreferences();
        assertEquals("FEMALE", saved.getGender());
        assertTrue(saved.getCategoryIds().isEmpty());
        assertTrue(saved.getCategories().isEmpty());

        profileService.updatePreferences(new UserPreferencesDto());

        assertNull(profileService.getUserPreferences().getGender());
        assertTrue(userPreferenceRepository.findByUser(testUser).isEmpty());
    }

    @Test
    void rejectsPreferencesForAnUnknownCategory() {
        UUID unknownCategory = UUID.randomUUID();
        UserPreferencesDto preferences = new UserPreferencesDto();
        preferences.setCategoryIds(List.of(unknownCategory));

        ResourceNotFoundException error = assertThrows(ResourceNotFoundException.class,
                () -> profileService.updatePreferences(preferences));

        assertEquals("Category not found: " + unknownCategory, error.getMessage());
    }

    @Test
    public void sequentialUpdatesShouldWorkCorrectly() {
        // 1. Update Profile City
        UserProfileDto profileDto = UserProfileDto.builder()
                .cityId(testCity.getId())
                .build();
        profileService.updateProfile(profileDto);

        User user = userRepository.findByEmail(TEST_EMAIL).orElseThrow();
        assertNotNull(user.getCity());
        assertEquals(testCity.getId(), user.getCity().getId());

        // 2. Update Profile Gender
        profileDto = UserProfileDto.builder()
                .gender("MALE")
                .build();
        profileService.updateProfile(profileDto);

        user = userRepository.findByEmail(TEST_EMAIL).orElseThrow();
        assertEquals("MALE", user.getGender());
        assertNotNull(user.getCity());
        assertEquals(testCity.getId(), user.getCity().getId()); // Ensure city was not overwritten by null

        // 3. Update Preferences
        UserPreferencesDto prefDto = new UserPreferencesDto();
        prefDto.setCategoryIds(List.of(testCategory.getId()));
        prefDto.setGender("FEMALE");
        profileService.updatePreferences(prefDto);

        UserPreferencesDto resultPrefs = profileService.getUserPreferences();
        assertEquals("FEMALE", resultPrefs.getGender());
        assertEquals(1, resultPrefs.getCategoryIds().size());

        // 4. Update Profile Age
        profileDto = UserProfileDto.builder()
                .age(30)
                .build();
        profileService.updateProfile(profileDto);

        user = userRepository.findByEmail(TEST_EMAIL).orElseThrow();
        assertEquals(30, user.getAge());
        assertEquals("MALE", user.getGender());
        assertNotNull(user.getCity());
        assertEquals(testCity.getId(), user.getCity().getId());
    }
}
