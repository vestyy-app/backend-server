package com.vestyy.backend.service.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.vestio.common.error.BadRequestException;
import com.vestyy.backend.entity.auth.Pin;
import com.vestyy.backend.entity.auth.PinPurpose;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.event.auth.PasswordChanged;
import com.vestyy.backend.event.auth.PasswordResetPinCreated;
import com.vestyy.backend.repository.auth.PinRepository;
import com.vestyy.backend.service.common.AbstractServiceIT;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUserGlobalSignOutRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;

@RecordApplicationEvents
class PasswordResetServiceIT extends AbstractServiceIT {
    private static final String NEW_PASSWORD = "NewPassword123!";

    @Autowired
    AccountSecurityService accountSecurityService;

    @Autowired
    PinRepository pins;

    @Autowired
    ApplicationEvents events;

    @Autowired
    EmailPinCodec codes;

    private PasswordResetPinCreated latestEvent() {
        return events.stream(PasswordResetPinCreated.class)
                .reduce((first, last) -> last)
                .orElseThrow();
    }

    private Pin latestPin() {
        return pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(testUser.getId(), PinPurpose.PASSWORD_RESET)
                .orElseThrow();
    }

    @Test
    void missingCognitoAccountReturnsEmailNotFoundWithoutChangingLocalAccount() {
        accountSecurityService.requestPasswordReset(TEST_EMAIL);
        PasswordResetPinCreated event = latestEvent();
        when(cognitoClient.adminSetUserPassword(any(AdminSetUserPasswordRequest.class)))
                .thenThrow(UserNotFoundException.builder().build());
        BadRequestException failure = assertThrows(
                BadRequestException.class,
                () -> accountSecurityService.resetPassword(TEST_EMAIL, event.pin(), NEW_PASSWORD));
        assertEquals("ERR_EMAIL_NOT_FOUND", failure.getErrorCode().name());
        assertEquals(0, latestPin().getAttempts());
        assertNull(userRepository.findById(testUser.getId()).orElseThrow().getPasswordChangedAt());
        assertEquals(0, events.stream(PasswordChanged.class).count());
    }

    @Test
    void missingEmailReturnsSpecificBadRequestAndNeverCreatesPins() {
        BadRequestException requestFailure = assertThrows(
                BadRequestException.class, () -> accountSecurityService.requestPasswordReset("missing@example.com"));
        assertEquals("ERR_EMAIL_NOT_FOUND", requestFailure.getErrorCode().name());
        BadRequestException resetFailure = assertThrows(
                BadRequestException.class,
                () -> accountSecurityService.resetPassword("missing@example.com", "123456", NEW_PASSWORD));
        assertEquals("ERR_EMAIL_NOT_FOUND", resetFailure.getErrorCode().name());
        assertEquals(0, events.stream(PasswordResetPinCreated.class).count());
        assertTrue(pins.findAll().isEmpty());
        verifyNoInteractions(cognitoClient);
    }

    @Test
    void activationCodeCannotResetPassword() {
        Pin activation = new Pin();
        activation.setId(UUID.randomUUID());
        activation.setUserId(testUser.getId());
        activation.setPurpose(PinPurpose.ACCOUNT_ACTIVATION);
        activation.setPinHash(codes.hash(activation.getId(), "123456"));
        activation.setCreatedAt(Instant.now());
        activation.setExpiresAt(Instant.now().plusSeconds(600));
        pins.saveAndFlush(activation);
        assertThrows(
                BadRequestException.class,
                () -> accountSecurityService.resetPassword(TEST_EMAIL, "123456", NEW_PASSWORD));
        assertEquals(0, pins.findById(activation.getId()).orElseThrow().getAttempts());
        verifyNoInteractions(cognitoClient);
    }

    @Test
    void expiredCodeAndFiveCommittedWrongAttemptsCannotResetPassword() {
        accountSecurityService.requestPasswordReset(TEST_EMAIL);
        PasswordResetPinCreated event = latestEvent();
        Pin pin = latestPin();
        pin.setExpiresAt(Instant.now().minusSeconds(1));
        pins.saveAndFlush(pin);
        assertThrows(
                BadRequestException.class,
                () -> accountSecurityService.resetPassword(TEST_EMAIL, event.pin(), NEW_PASSWORD));
        pin.setExpiresAt(Instant.now().plusSeconds(600));
        pins.saveAndFlush(pin);
        String wrong = event.pin().equals("000000") ? "000001" : "000000";
        for (int i = 1; i <= 5; i++) {
            assertThrows(
                    BadRequestException.class,
                    () -> accountSecurityService.resetPassword(TEST_EMAIL, wrong, NEW_PASSWORD));
            assertEquals(i, latestPin().getAttempts());
        }
        assertThrows(
                BadRequestException.class,
                () -> accountSecurityService.resetPassword(TEST_EMAIL, event.pin(), NEW_PASSWORD));
        verifyNoInteractions(cognitoClient);
    }

    @Test
    void cooldownAndUnverifiedAccountsDoNotIssueExtraCodes() {
        accountSecurityService.requestPasswordReset(TEST_EMAIL);
        accountSecurityService.requestPasswordReset(TEST_EMAIL);
        User unverified = createTestUser("unverified-reset@example.com");
        unverified.setEmailVerified(false);
        userRepository.saveAndFlush(unverified);
        accountSecurityService.requestPasswordReset(unverified.getEmail());
        assertEquals(1, events.stream(PasswordResetPinCreated.class).count());
        assertEquals(
                1,
                pins.findAll().stream()
                        .filter(pin -> pin.getPurpose() == PinPurpose.PASSWORD_RESET)
                        .count());
        verifyNoInteractions(cognitoClient);
    }

    @Test
    void providerFailureLeavesCodeAvailableAndAccountUnchanged() {
        accountSecurityService.requestPasswordReset(TEST_EMAIL);
        PasswordResetPinCreated event = latestEvent();
        when(cognitoClient.adminSetUserPassword(any(AdminSetUserPasswordRequest.class)))
                .thenThrow(CognitoIdentityProviderException.builder()
                        .message("Unavailable")
                        .build())
                .thenReturn(AdminSetUserPasswordResponse.builder().build());
        assertThrows(
                CognitoIdentityProviderException.class,
                () -> accountSecurityService.resetPassword(TEST_EMAIL, event.pin(), NEW_PASSWORD));
        assertNotNull(latestPin());
        assertNull(userRepository.findById(testUser.getId()).orElseThrow().getPasswordChangedAt());
        assertEquals(0, events.stream(PasswordChanged.class).count());
        accountSecurityService.resetPassword(TEST_EMAIL, event.pin(), NEW_PASSWORD);
        verify(cognitoClient, timeout(2000)).adminUserGlobalSignOut(any(AdminUserGlobalSignOutRequest.class));
    }

    @Test
    void passwordPolicyFailureDoesNotConsumeValidCode() {
        accountSecurityService.requestPasswordReset(TEST_EMAIL);
        PasswordResetPinCreated event = latestEvent();
        when(cognitoClient.adminSetUserPassword(any(AdminSetUserPasswordRequest.class)))
                .thenThrow(InvalidPasswordException.builder().build());
        BadRequestException failure = assertThrows(
                BadRequestException.class,
                () -> accountSecurityService.resetPassword(TEST_EMAIL, event.pin(), NEW_PASSWORD));
        assertEquals("ERR_PASSWORD_POLICY", failure.getErrorCode().name());
        assertEquals(0, latestPin().getAttempts());
        assertNull(userRepository.findById(testUser.getId()).orElseThrow().getPasswordChangedAt());
    }
}
