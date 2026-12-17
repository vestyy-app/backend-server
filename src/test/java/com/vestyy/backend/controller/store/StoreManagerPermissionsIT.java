package com.vestyy.backend.controller.store;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.service.asset.AssetService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class StoreManagerPermissionsIT extends AbstractControllerTest {
    @Autowired
    StoreRepository stores;

    @MockitoBean
    AssetService assets;

    Store shop;
    User manager;

    @BeforeEach
    void managerFixture() throws Exception {
        testUser.setAccountType(AccountType.PRO);
        testUser = userRepository.saveAndFlush(testUser);
        shop = stores.saveAndFlush(Store.builder()
                .id(UUID.randomUUID())
                .owner(testUser)
                .slug("manager-shop")
                .shopName("Manager shop")
                .build());
        manager = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("manager")
                .email("manager@example.com")
                .firstName("Manager")
                .lastName("User")
                .build());
        mockMvc.perform(post("/api/account/stores/{id}/members", shop.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"manager@example.com\",\"type\":\"MANAGER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MANAGER"));
        acceptStoreInvitation(manager, shop.getId());
    }

    @Test
    void managersCanReadSettingsButCannotUpdateDetailsOrPictures() throws Exception {
        mockMvc.perform(get("/api/account/stores/{id}", shop.getId()).with(authenticatedUser(manager)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/account/stores/{id}", shop.getId())
                        .with(authenticatedUser(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shopName\":\"Denied\"}"))
                .andExpect(status().isForbidden());
        for (String kind : List.of("profile", "cover")) {
            mockMvc.perform(multipart("/api/account/stores/{id}/images/{kind}", shop.getId(), kind)
                            .file(new MockMultipartFile("image", "image.png", "image/png", new byte[] {1, 2, 3}))
                            .with(authenticatedUser(manager)))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(assets);
        mockMvc.perform(delete("/api/account/stores/{id}", shop.getId()).with(authenticatedUser(manager)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/account/stores/{id}/members", shop.getId()).with(authenticatedUser(manager)))
                .andExpect(status().isOk());
    }

    @Test
    void onlyManagersCanBeInvitedAndOwnershipCannotBeGranted() throws Exception {
        for (String role : List.of("OWNER", "EDITOR", "ADMIN")) {
            mockMvc.perform(post("/api/account/stores/{id}/members", shop.getId())
                            .with(authenticatedUser(testUser))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"new@example.com\",\"type\":\"" + role + "\"}"))
                    .andExpect(status().isBadRequest());
        }
    }
}
