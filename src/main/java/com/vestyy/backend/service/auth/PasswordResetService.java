package com.vestyy.backend.service.auth;

import com.vestyy.backend.entity.auth.Pin;
import com.vestyy.backend.entity.auth.PinPurpose;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.event.auth.PasswordChanged;
import com.vestyy.backend.event.auth.PasswordResetPinCreated;
import com.vestyy.backend.http.common.ErrorCode;
import com.vestyy.backend.http.common.exception.BadRequestException;
import com.vestyy.backend.repository.auth.PinRepository;
import com.vestyy.backend.repository.user.UserRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminSetUserPasswordRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminUserGlobalSignOutRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PasswordHistoryPolicyViolationException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {
    private final UserRepository users;
    private final PinRepository pins;
    private final EmailPinCodec codes;
    private final CognitoIdentityProviderClient cognito;
    private final ApplicationEventPublisher events;
    @Value("${cognito.user-pool-id}") private String poolId;

    /**
     * Creates a hashed password-reset PIN valid for ten minutes and emits its email event.
     * Unverified accounts and requests within the one-minute resend interval are ignored.
     *
     * @param email account email address; surrounding whitespace is removed
     * @throws BadRequestException if the account does not exist
     */
    @Transactional
    public void request(String email) {
        User user = existingUser(email);
        if (!user.isEmailVerified()) return;
        Instant now = Instant.now();
        var latest = pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.PASSWORD_RESET);
        if (latest.isPresent() && latest.get().getCreatedAt().plusSeconds(60).isAfter(now)) return;
        String code;
        do {
            code = codes.generate();
        } while (latest.isPresent() && codes.matches(latest.get().getId(), latest.get().getPinHash(), code));
        Pin pin = new Pin();
        pin.setId(UUID.randomUUID());
        pin.setUserId(user.getId());
        pin.setPurpose(PinPurpose.PASSWORD_RESET);
        pin.setPinHash(codes.hash(pin.getId(), code));
        pin.setCreatedAt(now);
        pin.setExpiresAt(now.plusSeconds(600));
        pins.save(pin);
        events.publishEvent(new PasswordResetPinCreated(pin.getId(), user.getId(), user.getEmail(), code, pin.getExpiresAt()));
    }

    /**
     * Validates the latest reset PIN, sets a permanent Cognito password, records the session
     * cutoff, removes reset PINs and emits a password-change event. Failed PIN attempts are
     * committed even on validation failure; five failed attempts exhaust the PIN.
     *
     * @param email account email address
     * @param code PIN from the latest reset email
     * @param newPassword replacement password satisfying the Cognito password policy
     * @throws BadRequestException if the account or PIN is invalid, the PIN expired or exhausted its attempts, or the password violates policy
     */
    @Transactional(noRollbackFor = BadRequestException.class)
    public void reset(String email, String code, String newPassword) {
        var user = existingUser(email);
        if (!user.isEmailVerified()) throw invalid();
        var pin = pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.PASSWORD_RESET).orElseThrow(this::invalid);
        if (!pin.getExpiresAt().isAfter(Instant.now()) || pin.getAttempts() >= 5) throw invalid();
        if (!codes.matches(pin.getId(), pin.getPinHash(), code)) {
            pin.setAttempts(pin.getAttempts() + 1);
            throw invalid();
        }
        try {
            cognito.adminSetUserPassword(AdminSetUserPasswordRequest.builder().userPoolId(poolId)
                    .username(user.getEmail()).password(newPassword).permanent(true).build());
        } catch (UserNotFoundException failure) {
            throw emailNotFound();
        } catch (InvalidPasswordException | PasswordHistoryPolicyViolationException failure) {
            throw new BadRequestException(ErrorCode.ERR_PASSWORD_POLICY, "Choose a new password that meets the password policy and has not been used recently.");
        }
        user.setPasswordChangedAt(Instant.now());
        pins.deleteByUserIdAndPurpose(user.getId(), PinPurpose.PASSWORD_RESET);
        events.publishEvent(new PasswordChanged(user.getId(), user.getEmail(), pin.getId()));
    }

    /**
     * Attempts Cognito global sign-out after the password-reset transaction commits, before
     * the successful reset response returns. Failures are logged; the database session cutoff remains enforced.
     *
     * @param event completed password reset snapshot
     */
    // Finish revocation before returning the successful reset response.
    @TransactionalEventListener
    public void revokeSessions(PasswordChanged event) {
        try {
            cognito.adminUserGlobalSignOut(AdminUserGlobalSignOutRequest.builder()
                    .userPoolId(poolId).username(event.email()).build());
        } catch (Exception failure) {
            // The database session cutoff still rejects old JWTs, including refreshed tokens with old auth_time.
            log.error("Cognito session revocation failed for account {} ({})", event.userId(), failure.getClass().getSimpleName());
        }
    }

    private User existingUser(String email) {
        return users.lockByEmail(email.strip()).orElseThrow(this::emailNotFound);
    }

    private BadRequestException emailNotFound() {
        return new BadRequestException(ErrorCode.ERR_EMAIL_NOT_FOUND, "Your email wasn't found.");
    }

    private BadRequestException invalid() {
        return new BadRequestException(ErrorCode.ERR_INVALID_RESET_PIN, "Invalid or expired reset PIN. Use the latest email or request another PIN.");
    }
}
