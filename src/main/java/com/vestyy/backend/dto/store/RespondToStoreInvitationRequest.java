package com.vestyy.backend.dto.store;

import com.vestyy.backend.entity.store.StoreInvitationStatus;
import jakarta.validation.constraints.*;

public record RespondToStoreInvitationRequest(@NotNull StoreInvitationStatus status) {
    @AssertTrue(message = "Choose ACCEPTED or DECLINED")
    public boolean isResponse() {
        return status == StoreInvitationStatus.ACCEPTED || status == StoreInvitationStatus.DECLINED;
    }
}
