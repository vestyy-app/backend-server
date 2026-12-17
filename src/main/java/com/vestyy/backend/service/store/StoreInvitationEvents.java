package com.vestyy.backend.service.store;

import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.event.StoreInvitationCreatedEvent;
import com.vestio.common.event.StoreInvitationRespondedEvent;
import com.vestyy.backend.entity.store.StoreInvitationStatus;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.repository.store.StoreInvitationRepository;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.service.notification.NotificationService;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
public class StoreInvitationEvents {
    private final StoreInvitationRepository invitations;
    private final UserRepository users;
    private final StoreInvitationService service;
    private final NotificationService notifications;

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void invited(StoreInvitationCreatedEvent event) {
        if (event.recipientId() == null) return;
        invitations
                .findForUpdateById(event.invitationId())
                .filter(i -> i.getStatus() == StoreInvitationStatus.PENDING)
                .ifPresent(
                        i -> users.findById(event.recipientId()).ifPresent(user -> service.notifyRecipient(i, user)));
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void accountCreated(AccountCreated event) {
        users.findById(event.userId())
                .ifPresent(user -> invitations
                        .findPendingIdsByEmail(event.email().strip().toLowerCase(Locale.ROOT))
                        .forEach(id -> invitations
                                .findForUpdateById(id)
                                .filter(i -> i.getStatus() == StoreInvitationStatus.PENDING)
                                .ifPresent(locked -> service.notifyRecipient(locked, user))));
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void answered(StoreInvitationRespondedEvent event) {
        if (users.existsById(event.inviterId()))
            notifications.notifyUser(event.inviterId(), NotificationType.STORE_INVITATION_RESPONDED, event.payload());
        if (!"ACCEPTED".equals(event.payload().status()) && users.existsById(event.recipientId()))
            notifications.notifyUser(event.recipientId(), NotificationType.STORE_INVITATION_RESPONDED, event.payload());
    }
}
