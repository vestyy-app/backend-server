package com.vestyy.backend.flow.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

import com.vestio.common.error.BadRequestException;
import com.vestyy.backend.entity.auth.Pin;
import com.vestyy.backend.entity.auth.PinPurpose;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.event.auth.VerificationPinCreated;
import com.vestyy.backend.repository.auth.PinRepository;
import com.vestyy.backend.service.auth.AccountSecurityService;
import com.vestyy.backend.service.common.AbstractServiceIT;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.cognitoidentityprovider.model.*;

@Transactional
@RecordApplicationEvents
public class AccountActivationFlowIT extends AbstractServiceIT {

    @Autowired
    private ApplicationEvents applicationEvents;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private AccountSecurityService accountSecurityService;

    @Autowired
    private PinRepository pins;

    private User unverifiedUser() {
        User user = createTestUser("verify@example.com");
        user.setEmailVerified(false);
        userRepository.saveAndFlush(user);
        return user;
    }

    @Test
    void confirmsLatestPinAndDeletesAllPins() {
        User user = unverifiedUser();
        accountSecurityService.issueVerificationPin(user);
        VerificationPinCreated old = applicationEvents.stream(VerificationPinCreated.class)
                .findFirst()
                .orElseThrow();
        Pin stored = pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.ACCOUNT_ACTIVATION)
                .orElseThrow();
        assertNotEquals(old.pin(), stored.getPinHash());
        stored.setCreatedAt(Instant.now().minusSeconds(61));
        pins.saveAndFlush(stored);
        accountSecurityService.resendVerificationPin(user.getEmail());
        VerificationPinCreated latest = applicationEvents.stream(VerificationPinCreated.class)
                .reduce((a, b) -> b)
                .orElseThrow();
        // The old PIN hash cannot validate against the latest row, even in the unlikely case codes
        // repeat.
        assertNotEquals(old.id(), latest.id());
        if (!old.pin().equals(latest.pin())) {
            assertThrows(
                    BadRequestException.class, () -> accountSecurityService.confirmEmail(user.getEmail(), old.pin()));
        }
        accountSecurityService.confirmEmail(user.getEmail(), latest.pin());
        entityManager.flush();
        entityManager.clear();
        assertTrue(userRepository.findById(user.getId()).orElseThrow().isEmailVerified());
        assertTrue(pins.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), PinPurpose.ACCOUNT_ACTIVATION)
                .isEmpty());
        verify(cognitoClient).adminConfirmSignUp(any(AdminConfirmSignUpRequest.class));
        verify(cognitoClient).adminUpdateUserAttributes(any(AdminUpdateUserAttributesRequest.class));
        assertEquals(1, applicationEvents.stream(AccountCreated.class).count());
    }
}
