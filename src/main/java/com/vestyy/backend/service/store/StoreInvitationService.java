package com.vestyy.backend.service.store;

import com.vestio.common.entity.enums.NotificationType;
import com.vestio.common.event.StoreInvitationCreatedEvent;
import com.vestio.common.event.StoreInvitationRespondedEvent;
import com.vestio.common.event.payload.StoreInvitationNotificationPayload;
import com.vestyy.backend.dto.store.StoreInvitationDto;
import com.vestyy.backend.entity.permission.*;
import com.vestyy.backend.entity.store.*;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.permission.PermissionRepository;
import com.vestyy.backend.repository.store.StoreInvitationRepository;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.notification.NotificationService;
import com.vestyy.backend.service.permission.PermissionService;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class StoreInvitationService {
    private final StoreInvitationRepository invitations;
    private final UserRepository users;
    private final PermissionRepository grants;
    private final PermissionService permissions;
    private final UserContext context;
    private final ApplicationEventPublisher events;
    private final NotificationService notifications;

    @Transactional
    public StoreInvitationDto invite(UUID storeId, String address, PermissionType role) {
        Store store = permissions.requireStore(storeId, StoreCapability.MANAGE_MEMBERS);
        users.findForUpdateById(store.getOwner().getId()).orElseThrow();
        if (role != PermissionType.MANAGER) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose MANAGER");
        String email = normalize(address);
        User recipient = users.findByEmail(email).orElse(null);
        if (recipient != null
                && (recipient.getId().equals(store.getOwner().getId())
                        || grants.findByResourceTypeAndResourceIdAndUserId(
                                        ResourceType.STORE, storeId, recipient.getId())
                                .isPresent())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "User is already a member");
        }
        StoreInvitation previous =
                invitations.findByStoreIdAndEmail(storeId, email).orElse(null);
        if (previous != null && previous.getStatus() == StoreInvitationStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An invitation is already pending");
        }
        if (previous != null) {
            // A fresh ID prevents an old browser prompt from accepting a newly offered role.
            invitations.delete(previous);
            invitations.flush();
        }
        StoreInvitation invitation = new StoreInvitation();
        invitation.setStore(store);
        invitation.setInviter(context.getCurrentUser());
        invitation.setEmail(email);
        invitation.setRole(role);
        invitation.setStatus(StoreInvitationStatus.PENDING);
        invitation.setCreatedAt(Instant.now());
        invitation.setRespondedAt(null);
        invitation.setNotifiedUserId(null);
        invitations.saveAndFlush(invitation);
        permissions.record(store, "MEMBER_INVITED", invitation.getId());
        events.publishEvent(new StoreInvitationCreatedEvent(
                UUID.randomUUID(),
                invitation.getId(),
                storeId,
                store.getShopName(),
                invitation.getInviter().getId(),
                name(invitation.getInviter()),
                email,
                recipient == null ? null : recipient.getId(),
                role.name()));
        return dto(invitation);
    }

    @Transactional(readOnly = true)
    public List<StoreInvitationDto> pendingForStore(UUID storeId) {
        permissions.requireStore(storeId, StoreCapability.MANAGE_MEMBERS);
        return invitations.findByStoreIdAndStatusOrderByCreatedAtDesc(storeId, StoreInvitationStatus.PENDING).stream()
                .map(this::dto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<StoreInvitationDto> pendingForUser() {
        User user = verifiedRecipient();
        return invitations
                .findByEmailAndStatusOrderByCreatedAtDesc(normalize(user.getEmail()), StoreInvitationStatus.PENDING)
                .stream()
                .map(this::dto)
                .toList();
    }

    @Transactional
    public StoreInvitationDto respond(UUID id, StoreInvitationStatus status) {
        User user = verifiedRecipient();
        UUID ownerId = invitations.findOwnerId(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        // Load the invitation only after the owner lock, so concurrent responses cannot use stale state.
        users.findForUpdateById(ownerId).orElseThrow();
        StoreInvitation invitation =
                invitations.findForUpdateById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!invitation.getEmail().equals(normalize(user.getEmail())))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (status != StoreInvitationStatus.ACCEPTED && status != StoreInvitationStatus.DECLINED)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (invitation.getStatus() == status) return dto(invitation);
        if (invitation.getStatus() != StoreInvitationStatus.PENDING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invitation already answered");
        Store store = invitation.getStore();
        if (status == StoreInvitationStatus.ACCEPTED) {
            Permission grant = grants.findByResourceTypeAndResourceIdAndUserId(
                            ResourceType.STORE, store.getId(), user.getId())
                    .orElse(null);
            if (grant == null && !store.getOwner().getId().equals(user.getId())) {
                grant = new Permission();
                grant.setUser(user);
                grant.setResourceType(ResourceType.STORE);
                grant.setResourceId(store.getId());
                grant.setType(invitation.getRole());
                grants.saveAndFlush(grant);
            }
        }
        invitation.setStatus(status);
        invitation.setRespondedAt(Instant.now());
        invitations.saveAndFlush(invitation);
        permissions.record(
                store,
                status == StoreInvitationStatus.ACCEPTED ? "INVITATION_ACCEPTED" : "INVITATION_DECLINED",
                user.getId());
        events.publishEvent(new StoreInvitationRespondedEvent(
                invitation.getInviter().getId(), user.getId(), payload(invitation, name(user))));
        return dto(invitation);
    }

    /** Delivered after commit, so notification consumers see the committed invitation state. */
    public void notifyRecipient(StoreInvitation invitation, User user) {
        if (user.getId().equals(invitation.getNotifiedUserId())) return;
        notifications.notifyUser(user.getId(), NotificationType.STORE_INVITATION_SENT, payload(invitation, name(user)));
        invitation.setNotifiedUserId(user.getId());
        invitations.save(invitation);
    }

    public StoreInvitationNotificationPayload payload(StoreInvitation invitation, String recipientName) {
        return new StoreInvitationNotificationPayload(
                invitation.getId(),
                invitation.getStore().getId(),
                invitation.getStore().getShopName(),
                invitation.getStore().getSlug(),
                name(invitation.getInviter()),
                recipientName,
                invitation.getRole().name(),
                invitation.getStatus().name());
    }

    public StoreInvitationDto dto(StoreInvitation i) {
        User recipient = users.findByEmail(i.getEmail()).orElse(null);
        return new StoreInvitationDto(
                i.getId(),
                i.getStore().getId(),
                i.getStore().getShopName(),
                i.getStore().getSlug(),
                i.getInviter().getId(),
                name(i.getInviter()),
                i.getInviter().getProfileImageKey(),
                i.getEmail(),
                recipient == null ? null : recipient.getId(),
                recipient == null ? null : name(recipient),
                recipient == null ? null : recipient.getProfileImageKey(),
                i.getRole().name(),
                i.getStatus().name(),
                i.getCreatedAt(),
                i.getRespondedAt());
    }

    private User verifiedRecipient() {
        User user = context.getCurrentUser();
        if (!user.isEmailVerified())
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Verify your email before responding to invitations");
        return user;
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public static String name(User user) {
        return (user.getFirstName() + " " + user.getLastName()).strip();
    }
}
