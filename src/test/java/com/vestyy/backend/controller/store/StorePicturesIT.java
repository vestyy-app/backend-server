package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

class StorePicturesIT extends AbstractControllerTest {
    @Autowired
    StoreRepository stores;

    @MockitoBean
    S3Client s3;

    private MockMultipartFile image() {
        return new MockMultipartFile(
                "image",
                "photo.png",
                "image/png",
                Base64.getDecoder()
                        .decode(
                                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j/1sAAAAASUVORK5CYII="));
    }

    private UUID create(String details) throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        String json = mockMvc.perform(post("/api/pro/stores")
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(details))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(objectMapper.readTree(json).get("id").asText());
    }

    @Test
    void nameAloneCreatesStoreAndOptionalFieldsCanBeCleared() throws Exception {
        UUID id = create("{\"shopName\":\"Minimal shop\"}");
        Store store = stores.findById(id).orElseThrow();
        assertThat(store.getDescription()).isNull();
        assertThat(store.getPhone()).isNull();
        assertThat(store.getProfileImageKey()).isNull();
        assertThat(store.getCoverImageKey()).isNull();
        mockMvc.perform(put("/api/pro/stores/{id}", id)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                          {"shopName":"Minimal shop","includeLocation":true,"city":"Casablanca","address":"  ","description":" ","phone":" "}
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.city").value("Casablanca"))
                .andExpect(jsonPath("$.address").doesNotExist())
                .andExpect(jsonPath("$.description").doesNotExist())
                .andExpect(jsonPath("$.phone").doesNotExist());
        mockMvc.perform(put("/api/pro/stores/{id}", id)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Shop\",\"includeLocation\":true}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void profileAndCoverArePersistedAndOnlyReplacedPictureIsDeleted() throws Exception {
        UUID id = create("{\"shopName\":\"Picture shop\"}");
        for (String kind : new String[] {"profile", "cover"}) {
            mockMvc.perform(multipart("/api/pro/stores/{id}/images/{kind}", id, kind)
                            .file(image())
                            .with(authenticatedUser(testUser)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$." + kind + "ImageKey").isString());
        }
        Store before = stores.findById(id).orElseThrow();
        String first = before.getProfileImageKey();
        assertThat(first).startsWith(testUser.getId() + "/stores/" + id + "/profile/");
        assertThat(before.getCoverImageKey()).contains("/cover/");
        mockMvc.perform(get("/api/stores/{slug}", before.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverImageKey").value(before.getCoverImageKey()));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/profile", id)
                        .file(image())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
        Store after = stores.findById(id).orElseThrow();
        assertThat(after.getProfileImageKey()).isNotEqualTo(first);
        assertThat(after.getCoverImageKey()).isEqualTo(before.getCoverImageKey());
        ArgumentCaptor<DeleteObjectRequest> deletion = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(deletion.capture());
        assertThat(deletion.getValue().key()).isEqualTo("users/" + first);
    }

    @Test
    void managerUploadsAreForbiddenBeforeAndAfterRevocation() throws Exception {
        UUID id = create("{\"shopName\":\"Managed shop\"}");
        User manager = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("manager-upload")
                .email("manager-upload@example.com")
                .firstName("Manager")
                .lastName("User")
                .build());
        mockMvc.perform(post("/api/account/stores/{id}/members", id)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"manager-upload@example.com\"}"))
                .andExpect(status().isOk());
        acceptStoreInvitation(manager, id);
        mockMvc.perform(multipart("/api/account/stores/{id}/images/profile", id)
                        .file(image())
                        .with(authenticatedUser(manager)))
                .andExpect(status().isForbidden());
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        mockMvc.perform(delete("/api/account/stores/{id}/members/{userId}", id, manager.getId())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        clearInvocations(s3);
        mockMvc.perform(multipart("/api/account/stores/{id}/images/profile", id)
                        .file(image())
                        .with(authenticatedUser(manager)))
                .andExpect(status().isForbidden());
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void invalidForeignAndUnauthenticatedUploadsNeverReachStorage() throws Exception {
        UUID id = create("{\"shopName\":\"Private shop\"}");
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/profile", id).file(image()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/profile", UUID.randomUUID())
                        .file(image())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/other", id)
                        .file(image())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/cover", id)
                        .file(new MockMultipartFile("image", "fake.png", "image/png", new byte[] {1, 2, 3}))
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(s3);
    }

    @Test
    void failedReplacementPreservesImageAndKeysCannotBeForgedViaDetails() throws Exception {
        UUID id = create("{\"shopName\":\"Saved shop\"}");
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/cover", id)
                        .file(image())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isOk());
        String key = stores.findById(id).orElseThrow().getCoverImageKey();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder()
                        .statusCode(503)
                        .message("Unavailable")
                        .build());
        mockMvc.perform(multipart("/api/pro/stores/{id}/images/cover", id)
                        .file(image())
                        .with(authenticatedUser(testUser)))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(put("/api/pro/stores/{id}", id)
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Saved" + " shop\",\"coverImageKey\":\"forged\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverImageKey").value(key));
        verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
    }
}
