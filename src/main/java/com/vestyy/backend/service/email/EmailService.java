package com.vestyy.backend.service.email;

import com.vestio.common.event.StoreInvitationCreatedEvent;
import com.vestyy.backend.config.email.EmailProperties;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.event.auth.PasswordChanged;
import com.vestyy.backend.event.auth.PasswordResetPinCreated;
import com.vestyy.backend.event.auth.VerificationPinCreated;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.lambda.LambdaAsyncClient;
import software.amazon.awssdk.services.lambda.model.InvocationType;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import tools.jackson.databind.json.JsonMapper;

/** Only committed application events request email delivery; Lambda owns templates and Resend. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {
    private final ObjectProvider<LambdaAsyncClient> lambda;
    private final EmailProperties properties;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /**
     * Requests a password-reset email after the PIN transaction commits. Delivery is asynchronous
     * through Lambda when email is enabled; invocation failures are logged.
     *
     * @param event reset PIN and expiry snapshot
     */
    @TransactionalEventListener
    public void sendPasswordReset(PasswordResetPinCreated event) {
        send("password-reset", event.id(), event.userId(), event.email(), pinValues(event.pin(), event.expiresAt()));
    }

    /**
     * Requests a password-change confirmation email after the reset transaction commits. Delivery
     * is asynchronous through Lambda when email is enabled; invocation failures are logged.
     *
     * @param event completed password reset snapshot
     */
    @TransactionalEventListener
    public void sendPasswordChanged(PasswordChanged event) {
        send("password-changed", event.resetId(), event.userId(), event.email(), Map.of());
    }

    /**
     * Requests a verification email after the PIN transaction commits. Delivery is asynchronous
     * through Lambda when email is enabled; invocation failures are logged.
     *
     * @param event verification PIN and expiry snapshot
     */
    @TransactionalEventListener
    public void sendVerification(VerificationPinCreated event) {
        send("verification", event.id(), event.userId(), event.email(), pinValues(event.pin(), event.expiresAt()));
    }

    /**
     * Requests a welcome email after the account activation transaction commits. Delivery is
     * asynchronous through Lambda when email is enabled; invocation failures are logged.
     *
     * @param event activated account snapshot
     */
    @TransactionalEventListener
    public void sendWelcome(AccountCreated event) {
        send(
                "welcome",
                event.userId(),
                event.userId(),
                event.email(),
                Map.of("firstName", event.firstName() == null ? "" : event.firstName()));
    }

    @TransactionalEventListener
    public void sendStoreInvitation(StoreInvitationCreatedEvent event) {
        send(
                event.recipientId() == null ? "store-invitation-signup" : "store-invitation",
                event.deliveryId(),
                event.recipientId(),
                event.recipientEmail(),
                Map.of(
                        "invitationId",
                        event.invitationId().toString(),
                        "storeName",
                        event.storeName(),
                        "inviterName",
                        event.inviterName(),
                        "role",
                        event.role()));
    }

    private static Map<String, String> pinValues(String pin, Instant expiresAt) {
        return Map.of("pin", pin, "expiresAt", expiresAt.toString());
    }

    private void send(String type, UUID deliveryId, UUID userId, String recipient, Map<String, String> values) {
        if (!properties.enabled()) {
            return;
        }
        if (properties.functionName() == null || properties.functionName().isBlank()) {
            log.warn("Email Lambda invocation skipped: type={}, userId={}, reason=missing-function", type, userId);
            return;
        }
        try {
            Map<String, String> payload = new HashMap<>(values);
            payload.put("type", type);
            payload.put("deliveryId", deliveryId.toString());
            payload.put("recipient", recipient);
            log.info("Email Lambda invocation requested: type={}, userId={}", type, userId);
            lambda.getObject()
                    .invoke(InvokeRequest.builder()
                            .functionName(properties.functionName())
                            .invocationType(InvocationType.EVENT)
                            .payload(SdkBytes.fromUtf8String(MAPPER.writeValueAsString(payload)))
                            .build())
                    .whenComplete((response, failure) -> {
                        if (failure != null
                                || response == null
                                || !Integer.valueOf(202).equals(response.statusCode())) {
                            log.error("Email Lambda invocation failed: type={}, userId={}", type, userId);
                        } else {
                            log.info("Email Lambda invocation accepted: type={}, userId={}", type, userId);
                        }
                    });
        } catch (Exception failure) {
            log.error("Email Lambda invocation failed: type={}, userId={}", type, userId);
        }
    }
}
