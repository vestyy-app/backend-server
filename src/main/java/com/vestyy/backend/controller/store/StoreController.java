package com.vestyy.backend.controller.store;

import com.vestyy.backend.dto.store.*;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.security.auth.annotations.CanManageStore;
import com.vestyy.backend.security.auth.annotations.ProRequired;
import com.vestyy.backend.security.auth.annotations.StoreOwner;
import com.vestyy.backend.service.store.StoreInvitationService;
import com.vestyy.backend.service.store.StoreService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping({"/api/pro/stores", "/api/account/stores"})
@AuthRequired
@RequiredArgsConstructor
public class StoreController {

    private final StoreService stores;
    private final StoreInvitationService invitations;

    @GetMapping("/current")
    @AuthRequired(storeRequired = true)
    public StoreAccessDto current() {
        return stores.currentAccess();
    }

    @GetMapping
    public List<StoreAccessDto> mine() {
        return stores.accessible();
    }

    @CanManageStore(StoreCapability.VIEW_STORE)
    @GetMapping("/{id}")
    public StoreDto settings(@PathVariable UUID id) {
        return stores.settings(id);
    }

    @PostMapping
    @ProRequired
    @ResponseStatus(HttpStatus.CREATED)
    public StoreDto create(@Valid @RequestBody StoreRequestDto request) {
        return stores.create(request);
    }

    @CanManageStore
    @PostMapping(path = "/{id}/images/{kind}", consumes = "multipart/form-data")
    public StoreDto uploadImage(
            @PathVariable UUID id, @PathVariable String kind, @RequestParam("image") MultipartFile image) {
        return stores.uploadImage(id, kind, image);
    }

    @CanManageStore(StoreCapability.MANAGE_MEMBERS)
    @GetMapping("/{id}/members")
    public List<StoreMemberDto> members(@PathVariable UUID id) {
        return stores.members(id);
    }

    @CanManageStore(StoreCapability.MANAGE_MEMBERS)
    @PostMapping({"/{id}/members", "/{id}/invitations"})
    public StoreInvitationDto addManager(@PathVariable UUID id, @Valid @RequestBody AddManagerRequest request) {
        return invitations.invite(id, request.email(), request.type());
    }

    @CanManageStore(StoreCapability.MANAGE_MEMBERS)
    @GetMapping("/{id}/invitations")
    public List<StoreInvitationDto> invitations(@PathVariable UUID id) {
        return invitations.pendingForStore(id);
    }

    @CanManageStore(StoreCapability.MANAGE_MEMBERS)
    @PutMapping("/{id}/members/{userId}")
    public StoreMemberDto updateMemberRole(
            @PathVariable UUID id, @PathVariable UUID userId, @Valid @RequestBody UpdateStoreMemberRequest request) {
        return stores.updateMemberRole(id, userId, request.type());
    }

    @CanManageStore(StoreCapability.MANAGE_MEMBERS)
    @DeleteMapping("/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeManager(@PathVariable UUID id, @PathVariable UUID userId) {
        stores.removeManager(id, userId);
    }

    @StoreOwner
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        stores.delete(id);
    }

    @CanManageStore
    @PutMapping("/{id}")
    public StoreDto update(@PathVariable UUID id, @Valid @RequestBody StoreRequestDto request) {
        return stores.update(id, request);
    }
}
