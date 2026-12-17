package com.vestyy.backend.service.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.vestio.common.error.BadRequestException;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;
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

        assertThrows(UnauthorizedException.class, () -> authService.login(request));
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
}
