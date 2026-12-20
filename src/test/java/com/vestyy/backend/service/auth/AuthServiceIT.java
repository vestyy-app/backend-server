package com.vestyy.backend.service.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.InternalException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestio.common.error.UnauthorizedException;
import com.vestyy.backend.dto.auth.JwtResponseDto;
import com.vestyy.backend.dto.auth.LoginRequestDto;
import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.event.auth.VerificationPinCreated;
import com.vestyy.backend.service.common.AbstractServiceIT;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.*;

@Transactional
@RecordApplicationEvents
public class AuthServiceIT extends AbstractServiceIT {

    @Autowired
    private ApplicationEvents applicationEvents;

    @Autowired
    private AuthService authService;

    @Autowired
    private EntityManager entityManager;

    @Test
    public void testSignup() {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("Jane");
        request.setLastName("Doe");
        request.setEmail("jane.doe@example.com");
        request.setPassword("Password123!");
        String userId = UUID.randomUUID().toString();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenReturn(SignUpResponse.builder().userSub(userId).build());

        authService.signup(request);

        // Verify Cognito call
        verify(cognitoClient).signUp(any(SignUpRequest.class));

        // Verify DB record
        User user = userRepository.findById(UUID.fromString(userId)).orElseThrow();
        assertEquals(request.getEmail(), user.getEmail());
        assertEquals(userId, user.getId().toString());
        assertNull(user.getGender());
        assertEquals(AccountType.REGULAR, user.getAccountType());
        VerificationPinCreated created = applicationEvents.stream(VerificationPinCreated.class)
                .findFirst()
                .orElseThrow();
        assertFalse(user.isEmailVerified());
        assertEquals(request.getEmail(), created.email());
        assertTrue(created.pin().matches("[0-9]{6}"));
    }

    @Test
    void signupSavesSelectedCityAndGender() {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("Jane");
        request.setLastName("Doe");
        request.setEmail("city-signup@example.com");
        request.setPassword("Password123!");
        request.setCityId(testCity.getId());
        request.setGender("FEMALE");
        request.setAccountType(AccountType.PRO);
        UUID userId = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenReturn(SignUpResponse.builder().userSub(userId.toString()).build());

        authService.signup(request);
        entityManager.flush();
        entityManager.clear();

        User user = userRepository.findById(userId).orElseThrow();
        assertEquals(testCity.getId(), user.getCity().getId());
        assertEquals("FEMALE", user.getGender());
        assertEquals(AccountType.PRO, user.getAccountType());
    }

    @Test
    void signupRejectsUnknownCityBeforeCreatingCognitoAccount() {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("Jane");
        request.setLastName("Doe");
        request.setEmail("invalid-city@example.com");
        request.setPassword("Password123!");
        request.setCityId(UUID.randomUUID());

        assertThrows(ResourceNotFoundException.class, () -> authService.signup(request));
        verifyNoInteractions(cognitoClient);
        assertTrue(userRepository.findByEmail(request.getEmail()).isEmpty());
    }

    @Test
    public void signupWithExistingEmailShouldThrowException() {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("Test");
        request.setLastName("User");
        request.setEmail(TEST_EMAIL); // Already exists from AbstractServiceIT
        request.setPassword("Password123!");

        assertThrows(BadRequestException.class, () -> authService.signup(request));
        assertEquals(0, applicationEvents.stream(AccountCreated.class).count());
    }

    @Test
    public void testLogin() {
        String email = "jane.doe@example.com";
        User user = createTestUser(email);

        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(email);
        request.setPassword("Password123!");

        AdminInitiateAuthResponse response = AdminInitiateAuthResponse.builder()
                .authenticationResult(AuthenticationResultType.builder()
                        .idToken("test-id-token")
                        .accessToken("test-access-token")
                        .refreshToken("test-refresh-token")
                        .expiresIn(3600)
                        .tokenType("Bearer")
                        .build())
                .build();

        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(response);

        JwtResponseDto result = authService.login(request);

        assertEquals("test-id-token", result.getIdToken());
        assertEquals("test-access-token", result.getAccessToken());
        assertEquals("test-refresh-token", result.getRefreshToken());
        assertEquals(
                new JwtResponseDto.DisplayName(user.getFirstName(), user.getLastName(), user.getProfileImageKey()),
                result.getDisplayName());
        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        entityManager.clear();
        assertEquals(
                user.getId(), userRepository.findByEmail(email).orElseThrow().getId());
        verifyNoMoreInteractions(cognitoClient);
    }

    @Test
    public void refreshShouldExchangeTheTokenWithCognito() {
        GetTokensFromRefreshTokenRequest request = GetTokensFromRefreshTokenRequest.builder()
                .clientId("test-client-id")
                .clientSecret("test-client-secret")
                .refreshToken("original-refresh")
                .build();
        when(cognitoClient.getTokensFromRefreshToken(request))
                .thenReturn(GetTokensFromRefreshTokenResponse.builder()
                        .authenticationResult(AuthenticationResultType.builder()
                                .accessToken("refreshed-access")
                                .idToken("refreshed-id")
                                .refreshToken("rotated-refresh")
                                .expiresIn(3600)
                                .tokenType("Bearer")
                                .build())
                        .build());

        JwtResponseDto result = authService.refresh("original-refresh");

        assertEquals("refreshed-access", result.getAccessToken());
        assertEquals("refreshed-id", result.getIdToken());
        assertEquals("rotated-refresh", result.getRefreshToken());
    }

    @Test
    public void refreshShouldRejectAnInvalidCognitoToken() {
        when(cognitoClient.getTokensFromRefreshToken(any(GetTokensFromRefreshTokenRequest.class)))
                .thenThrow(NotAuthorizedException.builder().build());

        assertThrows(UnauthorizedException.class, () -> authService.refresh("expired-refresh"));
    }

    @Test
    public void loginWithNonExistentEmailShouldThrowException() {
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("nonexistent@example.com");
        request.setPassword("Password123!");
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenThrow(UserNotFoundException.builder().build());

        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        verifyNoMoreInteractions(cognitoClient);
    }

    @Test
    void rejectsInvalidCredentialsForAnExistingUser() {
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenThrow(NotAuthorizedException.builder().build());
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(TEST_EMAIL);
        request.setPassword("invalid-password");

        assertThrows(UnauthorizedException.class, () -> authService.login(request));

        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        verifyNoMoreInteractions(cognitoClient);
    }

    private SignupRequestDto newSignup(String email) {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("New");
        request.setLastName("User");
        request.setEmail(email);
        request.setPassword("Password123!");
        return request;
    }

    private AdminGetUserResponse identity(UUID sub, String username, String email) {
        return AdminGetUserResponse.builder()
                .username(username)
                .userAttributes(
                        AttributeType.builder()
                                .name("sub")
                                .value(sub.toString())
                                .build(),
                        AttributeType.builder().name("email").value(email).build())
                .build();
    }

    private AdminInitiateAuthResponse authenticated() {
        return AdminInitiateAuthResponse.builder()
                .authenticationResult(AuthenticationResultType.builder()
                        .accessToken("access")
                        .idToken("id")
                        .refreshToken("refresh")
                        .expiresIn(3600)
                        .tokenType("Bearer")
                        .build())
                .build();
    }

    @Test
    void signupReplacesAnOrphanAndUsesOnlyTheNewCognitoSubject() {
        String email = "orphan-signup@example.com";
        UUID oldId = UUID.randomUUID(), newId = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build())
                .thenReturn(SignUpResponse.builder().userSub(newId.toString()).build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(oldId, "canonical-old-user", email));

        authService.signup(newSignup(email));
        entityManager.flush();
        entityManager.clear();

        User user = userRepository.findByEmail(email).orElseThrow();
        assertEquals(newId, user.getId());
        assertFalse(user.isEmailVerified());
        assertTrue(userRepository.findById(oldId).isEmpty());
        assertEquals(1, applicationEvents.stream(VerificationPinCreated.class).count());
        InOrder calls = inOrder(cognitoClient);
        calls.verify(cognitoClient).signUp(any(SignUpRequest.class));
        calls.verify(cognitoClient)
                .adminGetUser(AdminGetUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username(email)
                        .build());
        calls.verify(cognitoClient)
                .adminDeleteUser(AdminDeleteUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username("canonical-old-user")
                        .build());
        calls.verify(cognitoClient).signUp(any(SignUpRequest.class));
        calls.verifyNoMoreInteractions();
    }

    @Test
    void signupNeverDeletesAnIdentityLinkedBySubjectToAnExistingUser() {
        String email = "different-alias@example.com";
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(testUser.getId(), "existing-user", email));
        assertThrows(BadRequestException.class, () -> authService.signup(newSignup(email)));
        verify(cognitoClient, times(1)).signUp(any(SignUpRequest.class));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
        assertTrue(userRepository.existsById(testUser.getId()));
    }

    @Test
    void signupNeverDeletesAnIdentityLinkedByItsCanonicalEmail() {
        String email = "different-alias@example.com";
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "existing-user", TEST_EMAIL.toUpperCase()));
        assertThrows(BadRequestException.class, () -> authService.signup(newSignup(email)));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
    }

    @Test
    void signupRetriesOnceWhenTheOrphanHasAlreadyDisappeared() {
        String email = "already-removed@example.com";
        UUID id = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build())
                .thenReturn(SignUpResponse.builder().userSub(id.toString()).build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().build());
        authService.signup(newSignup(email));
        assertEquals(id, userRepository.findByEmail(email).orElseThrow().getId());
        verify(cognitoClient, times(2)).signUp(any(SignUpRequest.class));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
    }

    @Test
    void signupDoesNotRetryOrCreateLocalStateIfDeletionFails() {
        String email = "delete-failure@example.com";
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "orphan", email));
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(NotAuthorizedException.builder().build());
        ResponseStatusException failure =
                assertThrows(ResponseStatusException.class, () -> authService.signup(newSignup(email)));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatusCode());
        verify(cognitoClient, times(1)).signUp(any(SignUpRequest.class));
        assertTrue(userRepository.findByEmail(email).isEmpty());
        assertEquals(0, applicationEvents.stream(VerificationPinCreated.class).count());
    }

    @Test
    void signupRecoveryIsBoundedAndPasswordValidationStillAppliesToTheRetry() {
        String email = "retry-password@example.com";
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build())
                .thenThrow(InvalidPasswordException.builder().build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "orphan", email));
        assertThrows(BadRequestException.class, () -> authService.signup(newSignup(email)));
        verify(cognitoClient, times(2)).signUp(any(SignUpRequest.class));
        verify(cognitoClient, times(1)).adminDeleteUser(any(AdminDeleteUserRequest.class));
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }

    @Test
    void signupStopsAfterASecondDuplicateInsteadOfRepeatedlyDeleting() {
        String email = "still-exists@example.com";
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "orphan", email));
        assertThrows(BadRequestException.class, () -> authService.signup(newSignup(email)));
        verify(cognitoClient, times(2)).signUp(any(SignUpRequest.class));
        verify(cognitoClient, times(1)).adminDeleteUser(any(AdminDeleteUserRequest.class));
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }

    @Test
    void loginVerifiesThePasswordBeforeRemovingAnOrphanAndNeverReturnsTokens() {
        String email = "orphan-login@example.com";
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(authenticated());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "login-orphan", email));
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(email);
        request.setPassword("Password123!");
        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        InOrder calls = inOrder(cognitoClient);
        calls.verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        calls.verify(cognitoClient)
                .adminGetUser(AdminGetUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username(email)
                        .build());
        calls.verify(cognitoClient)
                .adminDeleteUser(AdminDeleteUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username("login-orphan")
                        .build());
        calls.verifyNoMoreInteractions();
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void loginNeverDeletesWhenCognitoRejectsThePasswordOrRequiresConfirmation(boolean unconfirmed) {
        RuntimeException rejection = unconfirmed
                ? UserNotConfirmedException.builder().build()
                : NotAuthorizedException.builder().build();
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenThrow(rejection);
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("unknown@example.com");
        request.setPassword("wrong");
        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        verifyNoMoreInteractions(cognitoClient);
    }

    @Test
    void loginNeverDeletesDuringAnIncompleteAuthenticationChallenge() {
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(AdminInitiateAuthResponse.builder()
                        .challengeName(ChallengeNameType.SMS_MFA)
                        .build());
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("challenge@example.com");
        request.setPassword("Password123!");
        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        verifyNoMoreInteractions(cognitoClient);
    }

    @Test
    void loginDoesNotDeleteAKnownLocalSubjectUnderAnOutdatedEmailAlias() {
        String email = "outdated-email@example.com";
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(authenticated());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(testUser.getId(), "known-user", email));
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(email);
        request.setPassword("Password123!");
        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
        assertTrue(userRepository.existsById(testUser.getId()));
    }

    @Test
    void loginFindsExistingUsersCaseInsensitivelyAndLeavesCognitoIdentityIntact() {
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(authenticated());
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(TEST_EMAIL.toUpperCase());
        request.setPassword("Password123!");
        assertEquals("access", authService.login(request).getAccessToken());
        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        verifyNoMoreInteractions(cognitoClient);
    }

    @Test
    void loginRejectsIncompleteSuccessResponsesWithoutDeleting() {
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(AdminInitiateAuthResponse.builder()
                        .authenticationResult(AuthenticationResultType.builder().build())
                        .build());
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("partial@example.com");
        request.setPassword("Password123!");
        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        verify(cognitoClient).adminInitiateAuth(any(AdminInitiateAuthRequest.class));
        verifyNoMoreInteractions(cognitoClient);
    }

    @Test
    void loginPreservesALocalAccountCreatedWhileAuthenticationWasInFlight() {
        String email = "created-during-login@example.com";
        UUID newId = UUID.randomUUID();
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenAnswer(invocation -> {
                    userRepository.saveAndFlush(User.builder()
                            .id(newId)
                            .slug("created-during-login")
                            .firstName("New")
                            .lastName("User")
                            .email(email)
                            .emailVerified(true)
                            .build());
                    return authenticated();
                });
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "old-cognito-user", email));
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(email);
        request.setPassword("Password123!");
        assertThrows(UnauthorizedException.class, () -> authService.login(request));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
        assertTrue(userRepository.existsById(newId));
    }

    @Test
    void signupPreservesALocalAccountFoundDuringProviderLookup() {
        String email = "created-during-lookup@example.com";
        UUID newId = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class))).thenAnswer(invocation -> {
            userRepository.saveAndFlush(User.builder()
                    .id(newId)
                    .slug("created-during-lookup")
                    .firstName("New")
                    .lastName("User")
                    .email(email)
                    .build());
            return identity(UUID.randomUUID(), "old-cognito-user", email);
        });
        assertThrows(BadRequestException.class, () -> authService.signup(newSignup(email)));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
        verify(cognitoClient, times(1)).signUp(any(SignUpRequest.class));
        assertTrue(userRepository.existsById(newId));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void signupNeverDeletesAnIdentityWithMissingSubjectOrUsername(boolean missingSubject) {
        String email = "invalid-provider-identity@example.com";
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build());
        AdminGetUserResponse identity = missingSubject
                ? AdminGetUserResponse.builder().username("invalid-user").build()
                : identity(UUID.randomUUID(), " ", email);
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(identity);
        assertThrows(InternalException.class, () -> authService.signup(newSignup(email)));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
    }

    @Test
    void loginReturnsUnavailableInsteadOfTokensWhenOrphanDeletionFails() {
        String email = "login-delete-failure@example.com";
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(authenticated());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "orphan", email));
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(NotAuthorizedException.builder().build());
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(email);
        request.setPassword("Password123!");
        ResponseStatusException failure = assertThrows(ResponseStatusException.class, () -> authService.login(request));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatusCode());
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }

    @Test
    void signupTreatsConcurrentProviderDeletionAsAlreadyCleanedUp() {
        String email = "concurrent-provider-removal@example.com";
        UUID newId = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder().build())
                .thenReturn(SignUpResponse.builder().userSub(newId.toString()).build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(identity(UUID.randomUUID(), "orphan", email));
        when(cognitoClient.adminDeleteUser(any(AdminDeleteUserRequest.class)))
                .thenThrow(UserNotFoundException.builder().build());
        authService.signup(newSignup(email));
        assertEquals(newId, userRepository.findByEmail(email).orElseThrow().getId());
        verify(cognitoClient, times(2)).signUp(any(SignUpRequest.class));
        verify(cognitoClient, times(1)).adminDeleteUser(any(AdminDeleteUserRequest.class));
    }
}
