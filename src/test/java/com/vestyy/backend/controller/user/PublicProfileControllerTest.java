package com.vestyy.backend.controller.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.listing.Listing;
import com.vestyy.backend.entity.user.User;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class PublicProfileControllerTest extends AbstractControllerTest {
    @Test
    void guestsSeeOnlyPublicIdentityFields() throws Exception {
        testUser = userRepository.findById(testUser.getId()).orElseThrow();
        testUser.setPhoneNumber("private-phone");
        testUser.setBio("Private profile field");
        testUser.setProfileImageKey(testUser.getId() + "/profile/photo.png");
        testUser.setCity(testCity);
        testUser = userRepository.saveAndFlush(testUser);
        mockMvc.perform(get("/api/users/{id}", testUser.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.firstName").value(testUser.getFirstName()))
                .andExpect(jsonPath("$.lastName").value(testUser.getLastName()))
                .andExpect(jsonPath("$.profileImageKey").value(testUser.getProfileImageKey()))
                .andExpect(jsonPath("$.city").value(testCity.getName()))
                .andExpect(jsonPath("$.joinedAt").value(testUser.getCreatedAt().toString()))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.phoneNumber").doesNotExist())
                .andExpect(jsonPath("$.bio").doesNotExist())
                .andExpect(jsonPath("$.emailVerified").doesNotExist());
    }

    @Test
    void profilesAndListingsCanBeResolvedByPersistedSlug() throws Exception {
        createTestListing("Slug listing", testUser, testCity, testCategory);
        mockMvc.perform(get("/api/users/{slug}", testUser.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.slug").value(testUser.getSlug()));
        mockMvc.perform(get("/api/users/{slug}/listings", testUser.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sellerSlug").value(testUser.getSlug()));
        mockMvc.perform(get("/api/users/{slug}", "missing-seller")).andExpect(status().isNotFound());
    }

    @Test
    void unicodeSlugsAreSharedByProfilesAndListingResponses() throws Exception {
        User seller = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .email("unicode@example.com")
                .firstName("Unicode")
                .lastName("Seller")
                .slug("نورة-بن-علي-2")
                .build());
        Listing listing = createTestListing("Unicode seller", seller, testCity, testCategory);
        mockMvc.perform(get("/api/users/{slug}", seller.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(seller.getSlug()));
        mockMvc.perform(get("/api/users/{slug}/listings", seller.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sellerSlug").value(seller.getSlug()));
        mockMvc.perform(get("/api/listings/{id}", listing.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sellerSlug").value(seller.getSlug()));
    }

    @Test
    void changingNamesDoesNotChangeOrOverrideThePersistedSlug() throws Exception {
        mockMvc.perform(put("/api/profile")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Changed\",\"slug\":\"someone-else\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(testUser.getSlug()));
        mockMvc.perform(get("/api/users/{slug}", testUser.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Changed"));
    }

    @Test
    void publicListingsArePaginatedAndNeverIncludePrivateStatusesOrOtherSellers() throws Exception {
        createTestListing("First available", testUser, testCity, testCategory);
        createTestListing("Second available", testUser, testCity, testCategory);
        for (ListingStatus status : ListingStatus.values()) {
            if (status == ListingStatus.AVAILABLE) {
                continue;
            }
            Listing hidden = createTestListing("Hidden " + status, testUser, testCity, testCategory);
            hidden.setStatus(status);
            listingRepository.save(hidden);
        }
        User other = userRepository.save(User.builder()
                .slug("fixture-" + UUID.randomUUID())
                .id(UUID.randomUUID())
                .email("other@example.com")
                .firstName("Other")
                .lastName("Seller")
                .build());
        createTestListing("Other seller", other, testCity, testCategory);
        String first = mockMvc.perform(
                        get("/api/users/{id}/listings", testUser.getId()).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].userId").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.items[0].status").value("AVAILABLE"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String second = mockMvc.perform(get("/api/users/{id}/listings", testUser.getId())
                        .param("size", "1")
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].userId").value(testUser.getId().toString()))
                .andExpect(jsonPath("$.items[0].status").value("AVAILABLE"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(first).at("/items/0/id").asText())
                .isNotEqualTo(objectMapper.readTree(second).at("/items/0/id").asText());
    }

    @Test
    void missingProfilesAndInvalidPaginationAreRejected() throws Exception {
        UUID missing = UUID.randomUUID();
        mockMvc.perform(get("/api/users/{id}", missing)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/users/{id}/listings", missing)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/users/{id}/listings", testUser.getId()).param("page", "-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/users/{id}/listings", testUser.getId()).param("size", "101"))
                .andExpect(status().isBadRequest());
    }
}
