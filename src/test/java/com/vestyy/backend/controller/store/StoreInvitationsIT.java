package com.vestyy.backend.controller.store;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.vestio.common.entity.Notification;
import com.vestio.common.entity.enums.NotificationType;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.*;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.repository.notification.NotificationRepository;
import com.vestyy.backend.repository.store.StoreInvitationRepository;
import com.vestyy.backend.repository.store.StoreRepository;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class StoreInvitationsIT extends AbstractControllerTest {
    @Autowired
    StoreRepository stores;

    @Autowired
    StoreInvitationRepository invitations;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JdbcTemplate jdbc;

    Store store;

    @BeforeEach
    void shop() {
        testUser.setAccountType(AccountType.PRO);
        testUser.setEmailVerified(true);
        userRepository.saveAndFlush(testUser);
        store = stores.saveAndFlush(Store.builder()
                .owner(testUser)
                .slug("invited-store")
                .shopName("Invited store")
                .build());
    }

    User recipient(String email) {
        return userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .slug("invitee-" + UUID.randomUUID())
                .email(email)
                .firstName("Invited")
                .lastName("User")
                .emailVerified(true)
                .profileImageKey("avatar-key")
                .build());
    }

    JsonNode invite(String email) throws Exception {
        String body = mockMvc.perform(post("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"type\":\"MANAGER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(body);
    }

    void respond(User user, String id, String response, int expected) throws Exception {
        mockMvc.perform(post("/api/account/store-invitations/{id}/response", id)
                        .with(authenticatedUser(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"" + response + "\"}"))
                .andExpect(status().is(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OWNER", "MANAGER"})
    void existingMembersCannotBeInvitedAgainEvenWithDifferentEmailCase(String targetRole) throws Exception {
        User member = recipient("existing-member@example.com");
        JsonNode accepted = invite(member.getEmail());
        String acceptedId = accepted.get("id").asString();
        respond(member, acceptedId, "ACCEPTED", 200);
        User target = targetRole.equals("OWNER") ? testUser : member;
        long invitationCount = invitations.count();
        long notificationCount = notifications.count();
        long grants = jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Long.class);
        long activities = jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Long.class);

        mockMvc.perform(post("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + target.getEmail().toUpperCase(Locale.ROOT)
                                + "\",\"type\":\"MANAGER\"}"))
                .andExpect(status().isConflict());

        assertThat(invitations.count()).isEqualTo(invitationCount);
        assertThat(notifications.count()).isEqualTo(notificationCount);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Long.class))
                .isEqualTo(grants);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM store_activity", Long.class))
                .isEqualTo(activities);
        assertThat(invitations
                        .findById(UUID.fromString(acceptedId))
                        .orElseThrow()
                        .getStatus()
                        .name())
                .isEqualTo("ACCEPTED");
        assertThat(stores.findById(store.getId()).orElseThrow().getOwner().getId())
                .isEqualTo(testUser.getId());
        assertThat(jdbc.queryForObject(
                        "SELECT permission_type FROM permissions WHERE resource_id=? AND user_id=?",
                        String.class,
                        store.getId(),
                        member.getId()))
                .isEqualTo("MANAGER");
    }

    @Test
    void existingRecipientGetsNotificationAndAccessOnlyAfterAcceptance() throws Exception {
        User user = recipient("invitee@example.com");
        JsonNode invitation = invite("INVITEE@example.com");
        assertThat(invitation.get("profileImageKey").asString()).isEqualTo("avatar-key");
        assertThat(notifications.findAll())
                .anyMatch(n ->
                        n.getUserId().equals(user.getId()) && n.getType() == NotificationType.STORE_INVITATION_SENT);
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(user)))
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/account/store-invitations").with(authenticatedUser(user)))
                .andExpect(jsonPath("$[0].storeId").value(store.getId().toString()));
        String id = invitation.get("id").asString();
        respond(user, id, "ACCEPTED", 200);
        respond(user, id, "ACCEPTED", 200);
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(user)))
                .andExpect(jsonPath("$[0].role").value("MANAGER"));
        mockMvc.perform(get("/api/account/store-invitations").with(authenticatedUser(user)))
                .andExpect(jsonPath("$.length()").value(0));
        respond(user, id, "DECLINED", 409);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTED", "DECLINED"})
    void responseNotifiesTheOriginalSenderEvenWhenTheyAreNotTheOwner(String decision) throws Exception {
        User sender = recipient("inviting-manager@example.com");
        String managerInvitation = mockMvc.perform(post("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"inviting-manager@example.com\",\"type\":\"MANAGER\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        respond(sender, objectMapper.readTree(managerInvitation).get("id").asString(), "ACCEPTED", 200);
        User user = recipient("manager-invitee@example.com");
        String body = mockMvc.perform(post("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(sender))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"manager-invitee@example.com\",\"type\":\"MANAGER\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = objectMapper.readTree(body).get("id").asString();
        respond(user, id, decision, 200);
        respond(user, id, decision, 200);
        List<Notification> responses = notifications.findAll().stream()
                .filter(n -> n.getType() == NotificationType.STORE_INVITATION_RESPONDED)
                .filter(n -> id.equals(String.valueOf(n.getPayload().get("invitationId"))))
                .toList();
        assertThat(responses)
                .filteredOn(n -> n.getUserId().equals(sender.getId()))
                .hasSize(1)
                .allSatisfy(notification -> {
                    assertThat(notification.getPayload())
                            .containsEntry("status", decision)
                            .containsEntry("recipientName", "Invited User")
                            .containsEntry("storeName", store.getShopName());
                    verify(publisher)
                            .dispatchNotificationEvent(
                                    argThat(dispatched -> dispatched.getId().equals(notification.getId())
                                            && dispatched.getUserId().equals(sender.getId())));
                });
        assertThat(responses)
                .extracting(n -> n.getUserId())
                .containsExactlyInAnyOrderElementsOf(
                        decision.equals("ACCEPTED") ? List.of(sender.getId()) : List.of(sender.getId(), user.getId()));
    }

    @Test
    void unknownEmailCanRegisterLaterAndAcceptTheOriginalInvitation() throws Exception {
        JsonNode invitation = invite("future@example.com");
        assertThat(invitation.get("userId").isNull()).isTrue();
        User user = recipient("future@example.com");
        new TransactionTemplate(transactions)
                .executeWithoutResult(tx ->
                        events.publishEvent(new AccountCreated(user.getId(), user.getEmail(), user.getFirstName())));
        assertThat(notifications.findAll())
                .anyMatch(n ->
                        n.getUserId().equals(user.getId()) && n.getType() == NotificationType.STORE_INVITATION_SENT);
        mockMvc.perform(get("/api/account/store-invitations").with(authenticatedUser(user)))
                .andExpect(jsonPath("$[0].id").value(invitation.get("id").asString()));
        respond(user, invitation.get("id").asString(), "ACCEPTED", 200);
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(user)))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void declineDoesNotGrantMembershipAndCanBeReinvited() throws Exception {
        User user = recipient("declines@example.com");
        JsonNode invitation = invite(user.getEmail());
        respond(user, invitation.get("id").asString(), "DECLINED", 200);
        respond(user, invitation.get("id").asString(), "DECLINED", 200);
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(user)))
                .andExpect(jsonPath("$.length()").value(0));
        JsonNode replacement = invite(user.getEmail());
        assertThat(replacement.get("id").asString())
                .isNotEqualTo(invitation.get("id").asString());
        respond(user, invitation.get("id").asString(), "ACCEPTED", 404);
        assertThat(invitations.count()).isEqualTo(1);
    }

    @Test
    void changingAnUnacceptedInviteCannotCreateMembership() throws Exception {
        User user = recipient("pending-role@example.com");
        invite(user.getEmail());
        mockMvc.perform(put("/api/account/stores/{id}/members/{userId}", store.getId(), user.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"MANAGER\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/account/stores").with(authenticatedUser(user)))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void otherUsersAndUnverifiedEmailsCannotRespond() throws Exception {
        User user = recipient("intended@example.com");
        User other = recipient("other@example.com");
        JsonNode invitation = invite(user.getEmail());
        respond(other, invitation.get("id").asString(), "ACCEPTED", 404);
        user.setEmailVerified(false);
        userRepository.saveAndFlush(user);
        respond(user, invitation.get("id").asString(), "ACCEPTED", 403);
        respond(testUser, invitation.get("id").asString(), "DECLINED", 404);
    }

    @Test
    void duplicatesInvalidRolesAndPendingResponsesAreRejected() throws Exception {
        User user = recipient("duplicate@example.com");
        JsonNode invitation = invite(user.getEmail());
        mockMvc.perform(post("/api/account/stores/{id}/members", store.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"duplicate@example.com\"}"))
                .andExpect(status().isConflict());
        respond(user, invitation.get("id").asString(), "PENDING", 400);
        mockMvc.perform(post("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(testUser))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"another@example.com\",\"type\":\"OWNER\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"another@example.com\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(user)))
                .andExpect(status().isForbidden());
    }

    @Test
    void concurrentOppositeResponsesCannotOverwriteEachOther() throws Exception {
        User user = recipient("concurrent@example.com");
        String id = invite(user.getEmail()).get("id").asString();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (String response : new String[] {"ACCEPTED", "DECLINED"}) {
                results.add(threads.submit(() -> {
                    start.await();
                    return mockMvc.perform(post("/api/account/store-invitations/{id}/response", id)
                                    .with(authenticatedUser(user))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"status\":\"" + response + "\"}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                }));
            }
            start.countDown();
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 409);
        }
    }

    @Test
    void pendingRowsAreShownUnderTheStoreAndDeletedWithIt() throws Exception {
        invite("pending@example.com");
        mockMvc.perform(get("/api/account/stores/{id}/invitations", store.getId())
                        .with(authenticatedUser(testUser)))
                .andExpect(jsonPath("$[0].email").value("pending@example.com"));
        mockMvc.perform(delete("/api/account/stores/{id}", store.getId()).with(authenticatedUser(testUser)))
                .andExpect(status().isNoContent());
        assertThat(invitations.count()).isZero();
    }
}
