package com.vestyy.backend.controller.store;

import com.vestyy.backend.dto.store.*;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.service.store.StoreInvitationService;
import jakarta.validation.Valid;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/account/store-invitations")
@AuthRequired
@RequiredArgsConstructor
public class StoreInvitationController {
    private final StoreInvitationService invitations;

    @GetMapping
    public List<StoreInvitationDto> pending() {
        return invitations.pendingForUser();
    }

    @PostMapping("/{id}/response")
    public StoreInvitationDto respond(
            @PathVariable UUID id, @Valid @RequestBody RespondToStoreInvitationRequest request) {
        return invitations.respond(id, request.status());
    }
}
