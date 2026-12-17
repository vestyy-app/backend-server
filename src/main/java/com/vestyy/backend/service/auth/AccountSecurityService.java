package com.vestyy.backend.service.auth;

import com.vestio.common.error.BadRequestException;
import com.vestyy.backend.entity.auth.Pin;
import com.vestyy.backend.entity.auth.PinPurpose;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.event.auth.PasswordChanged;
import com.vestyy.backend.event.auth.PasswordResetPinCreated;
import com.vestyy.backend.event.auth.VerificationPinCreated;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.repository.auth.PinRepository;
import com.vestyy.backend.repository.user.UserRepository;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminConfirmSignUpRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUpdateUserAttributesRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUserGlobalSignOutRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PasswordHistoryPolicyViolationException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;

/** Email verification, password reset and their PIN lifecycle. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountSecurityService {
    private final UserRepository users;
    private final PinRepository pins;
    private final EmailPinCodec codes;
    private final ApplicationEventPublisher events;
    private final CognitoIdentityProviderClient cognito;

    @Value("${cognito.user-pool-id}")
    private String poolId;

    /**
     * Creates a hashed activation PIN valid for ten minutes and emits its email event. Must be
     * called within the account transaction; callers serialize issuance for existing users.
     *
     * @param user account awaiting email verification
     * @throws BadRequestException if another activation PIN was issued within the last minute
     */
    public void issueVerificationPin(User user) {
        Instant now = Instant.now();
        Optional<Pin> latest =
                pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.ACCOUNT_ACTIVATION);
        if (latest.isPresent() && latest.get().getCreatedAt().plusSeconds(60).isAfter(now)) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_VERIFICATION_RATE_LIMITED,
                    "Please wait one minute before requesting another PIN.");
        }
        String code = codes.generate();
        Pin pin = createPin(user, PinPurpose.ACCOUNT_ACTIVATION, code, now);
        events.publishEvent(
                new VerificationPinCreated(pin.getId(), user.getId(), user.getEmail(), code, pin.getExpiresAt()));
    }

    /**
     * Issues another activation PIN for an existing unverified account. Missing or verified
     * accounts are ignored; locks the account while checking the resend interval.
     *
     * @param email account email address
     * @throws BadRequestException if the one-minute resend interval has not elapsed
     */
    @Transactional
    public void resendVerificationPin(String email) {
        users.findUserForUpdateByEmail(email)
                .filter(user -> !user.isEmailVerified())
                .ifPresent(this::issueVerificationPin);
    }

    /**
     * Confirms the latest activation PIN in Cognito and locally, removes activation PINs, and emits
     * the welcome event. Already verified accounts are unchanged. PIN attempts are committed even
     * on validation failure, with a maximum of five attempts.
     *
     * @param email account email address
     * @param code activation PIN from the latest email
     * @throws BadRequestException if the account or PIN is invalid, expired or has exhausted its
     *     attempts
     */
    // Commit failed attempts too, so retrying cannot reset the five-attempt limit.
    @Transactional(noRollbackFor = BadRequestException.class)
    public void confirmEmail(String email, String code) {
        User user = users.findUserForUpdateByEmail(email)
                .orElseThrow(() -> new BadRequestException(
                        ApiErrorCode.ERR_INVALID_VERIFICATION_PIN,
                        "Invalid or expired PIN. Use the latest email or request" + " another PIN."));
        if (user.isEmailVerified()) {
            return;
        }
        Pin pin = pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.ACCOUNT_ACTIVATION)
                .orElseThrow(() -> new BadRequestException(
                        ApiErrorCode.ERR_INVALID_VERIFICATION_PIN,
                        "Invalid or expired PIN. Use the latest email or request" + " another PIN."));
        if (!pin.getExpiresAt().isAfter(Instant.now()) || pin.getAttempts() >= 5) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_VERIFICATION_PIN,
                    "Invalid or expired PIN. Use the latest email or request another PIN.");
        }
        pin.setAttempts(pin.getAttempts() + 1);
        if (!codes.matches(pin.getId(), pin.getPinHash(), code)) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_VERIFICATION_PIN,
                    "Invalid or expired PIN. Use the latest email or request another PIN.");
        }
        try {
            cognito.adminConfirmSignUp(AdminConfirmSignUpRequest.builder()
                    .userPoolId(poolId)
                    .username(user.getEmail())
                    .build());
        } catch (NotAuthorizedException alreadyConfirmed) {
            // Recover if Cognito succeeded but the previous database commit failed.
            AdminGetUserResponse remote = cognito.adminGetUser(AdminGetUserRequest.builder()
                    .userPoolId(poolId)
                    .username(user.getEmail())
                    .build());
            if (remote.userStatus() != UserStatusType.CONFIRMED) {
                throw alreadyConfirmed;
            }
        }
        cognito.adminUpdateUserAttributes(AdminUpdateUserAttributesRequest.builder()
                .userPoolId(poolId)
                .username(user.getEmail())
                .userAttributes(AttributeType.builder()
                        .name("email_verified")
                        .value("true")
                        .build())
                .build());
        user.setEmailVerified(true);
        pins.deleteByUserIdAndPurpose(user.getId(), PinPurpose.ACCOUNT_ACTIVATION);
        events.publishEvent(new AccountCreated(user.getId(), user.getEmail(), user.getFirstName()));
    }

    /**
     * Creates a hashed password-reset PIN valid for ten minutes and emits its email event.
     * Unverified accounts and requests within the one-minute resend interval are ignored.
     *
     * @param email account email address; surrounding whitespace is removed
     * @throws BadRequestException if the account does not exist
     */
    @Transactional
    public void requestPasswordReset(String email) {
        User user = users.findUserForUpdateByEmail(email.strip())
                .orElseThrow(
                        () -> new BadRequestException(ApiErrorCode.ERR_EMAIL_NOT_FOUND, "Your email wasn't found."));
        if (!user.isEmailVerified()) {
            return;
        }

        Instant now = Instant.now();
        Optional<Pin> latest =
                pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.PASSWORD_RESET);
        if (latest.isPresent() && latest.get().getCreatedAt().plusSeconds(60).isAfter(now)) {
            return;
        }

        String code;
        do {
            code = codes.generate();
        } while (latest.isPresent()
                && codes.matches(latest.get().getId(), latest.get().getPinHash(), code));

        Pin pin = createPin(user, PinPurpose.PASSWORD_RESET, code, now);
        events.publishEvent(
                new PasswordResetPinCreated(pin.getId(), user.getId(), user.getEmail(), code, pin.getExpiresAt()));
    }

    /**
     * Validates the latest reset PIN, sets a permanent Cognito password, records the session
     * cutoff, removes reset PINs and emits a password-change event. Failed PIN attempts are
     * committed even on validation failure; five failed attempts exhaust the PIN.
     *
     * @param email account email address
     * @param code PIN from the latest reset email
     * @param newPassword replacement password satisfying the Cognito password policy
     * @throws BadRequestException if the account or PIN is invalid, the PIN expired or exhausted
     *     its attempts, or the password violates policy
     */
    @Transactional(noRollbackFor = BadRequestException.class)
    public void resetPassword(String email, String code, String newPassword) {
        User user = users.findUserForUpdateByEmail(email.strip())
                .orElseThrow(
                        () -> new BadRequestException(ApiErrorCode.ERR_EMAIL_NOT_FOUND, "Your email wasn't found."));
        if (!user.isEmailVerified()) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_RESET_PIN,
                    "Invalid or expired reset PIN. Use the latest email or request another PIN.");
        }
        Pin pin = pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.PASSWORD_RESET)
                .orElseThrow(() -> new BadRequestException(
                        ApiErrorCode.ERR_INVALID_RESET_PIN,
                        "Invalid or expired reset PIN. Use the latest email or" + " request another PIN."));
        if (!pin.getExpiresAt().isAfter(Instant.now()) || pin.getAttempts() >= 5) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_RESET_PIN,
                    "Invalid or expired reset PIN. Use the latest email or request another PIN.");
        }
        if (!codes.matches(pin.getId(), pin.getPinHash(), code)) {
            pin.setAttempts(pin.getAttempts() + 1);
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_RESET_PIN,
                    "Invalid or expired reset PIN. Use the latest email or request another PIN.");
        }
        try {
            cognito.adminSetUserPassword(AdminSetUserPasswordRequest.builder()
                    .userPoolId(poolId)
                    .username(user.getEmail())
                    .password(newPassword)
                    .permanent(true)
                    .build());
        } catch (UserNotFoundException failure) {
            throw new BadRequestException(ApiErrorCode.ERR_EMAIL_NOT_FOUND, "Your email wasn't found.");
        } catch (InvalidPasswordException | PasswordHistoryPolicyViolationException failure) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_PASSWORD_POLICY,
                    "Choose a new password that meets the password policy and has not been used" + " recently.");
        }
        user.setPasswordChangedAt(Instant.now());
        pins.deleteByUserIdAndPurpose(user.getId(), PinPurpose.PASSWORD_RESET);
        events.publishEvent(new PasswordChanged(user.getId(), user.getEmail(), pin.getId()));
    }

    /**
     * Attempts Cognito global sign-out after the password-reset transaction commits, before the
     * successful reset response returns. Failures are logged; the database session cutoff remains
     * enforced.
     *
     * @param event completed password reset snapshot
     */
    // Finish revocation before returning the successful reset response.
    @TransactionalEventListener
    public void revokeSessions(PasswordChanged event) {
        try {
            cognito.adminUserGlobalSignOut(AdminUserGlobalSignOutRequest.builder()
                    .userPoolId(poolId)
                    .username(event.email())
                    .build());
        } catch (Exception failure) {
            // The database session cutoff still rejects old JWTs, including refreshed tokens with
            // old auth_time.
            log.error(
                    "Cognito session revocation failed for account {} ({})",
                    event.userId(),
                    failure.getClass().getSimpleName());
        }
    }

    private Pin createPin(User user, PinPurpose purpose, String code, Instant now) {
        Pin pin = new Pin();
        pin.setUserId(user.getId());
        pin.setPurpose(purpose);
        pin.setPinHash(codes.hash(pin.getId(), code));
        pin.setCreatedAt(now);
        pin.setExpiresAt(now.plusSeconds(600));
        pins.save(pin);
        return pin;
    }
}
