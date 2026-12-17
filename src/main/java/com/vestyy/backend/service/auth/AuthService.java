package com.vestyy.backend.service.auth;

import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.InternalException;
import com.vestio.common.error.UnauthorizedException;
import com.vestyy.backend.dto.auth.JwtResponseDto;
import com.vestyy.backend.dto.auth.LoginRequestDto;
import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.user.UserMapper;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.service.catalog.CatalogService;
import com.vestyy.backend.service.user.UserSlugService;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.*;

/**
 * Service responsible for user authentication and account management. Integrates with AWS Cognito
 * for identity management and maintains local user records.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final CatalogService catalogService;
    private final UserRepository userRepository;
    private final CognitoIdentityProviderClient cognitoClient;
    private final UserMapper userMapper;
    private final UserSlugService userSlugs;
    private final AccountSecurityService accountSecurityService;

    @Value("${cognito.client-id}")
    private String clientId;

    @Value("${cognito.client-secret}")
    private String clientSecret;

    @Value("${cognito.token-expiration-seconds:86400}")
    private int tokenExpirationSeconds;

    @Value("${spring.profiles.active:default}")
    private String activeProfiles;

    /**
     * Checks if the 'local' profile is currently active.
     *
     * @return true if the local profile is active, false otherwise.
     */
    private boolean isLocalProfileActive() {
        if (activeProfiles == null) {
            return false;
        }
        return Arrays.asList(activeProfiles.split(",")).contains("local");
    }

    /**
     * Registers a new user. Creates the user in AWS Cognito and saves a corresponding user record
     * in the local database.
     *
     * Cognito-only identities are removed and signup is retried once with a fresh subject.
     *
     * @param request The signup request containing user details and password.
     * @throws BadRequestException if the email or Cognito subject is linked to a local user, or the
     *     password violates Cognito's password policy.
     */
    @Transactional
    public void signup(SignupRequestDto request) {
        requireUnusedEmail(request.getEmail());
        City city = request.getCityId() == null ? null : catalogService.getCity(request.getCityId());
        // Share the signup allocation lock with orphan cleanup until the local user commits.
        // A concurrent signup's Cognito identity must not be mistaken for an orphan.
        userRepository.lockSlugAllocation();
        requireUnusedEmail(request.getEmail());

        // 1. Create user in Cognito
        AttributeType emailAttr =
                AttributeType.builder().name("email").value(request.getEmail()).build();

        String secretHash = calculateSecretHash(clientId, clientSecret, request.getEmail());

        SignUpRequest signUpRequest = SignUpRequest.builder()
                .clientId(clientId)
                .secretHash(secretHash)
                .username(request.getEmail())
                .password(request.getPassword())
                .userAttributes(emailAttr)
                .build();

        SignUpResponse response;
        try {
            response = signUpWithOrphanRecovery(signUpRequest);
        } catch (InvalidPasswordException invalidPassword) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_PASSWORD_POLICY,
                    "Use at least 12 characters, including uppercase and lowercase letters, a"
                            + " number, and a symbol (for example, ! or @).");
        }

        // 2. Save user in local DB
        User user = userMapper.signupRequestToUser(request, UUID.fromString(response.userSub()));
        user.setAccountType(request.getAccountType() == null ? AccountType.REGULAR : request.getAccountType());
        user.setCity(city);
        user.setSlug(userSlugs.allocate(user.getFirstName(), user.getLastName()));

        userRepository.save(user);
        accountSecurityService.issueVerificationPin(user);
    }

    /**
     * Authenticates a user and returns a set of JWT tokens. Uses Cognito's ADMIN_NO_SRP_AUTH flow.
     *
     * A successfully authenticated Cognito-only identity is deleted and never receives tokens.
     *
     * @param request The login request containing email and password.
     * @return The JWT response containing ID, access, and refresh tokens.
     * @throws UnauthorizedException if the local user is missing, email is unverified or
     *     credentials are invalid.
     */
    @Transactional
    public JwtResponseDto login(LoginRequestDto request) {
        User user = userRepository.findByEmailIgnoreCase(request.getEmail()).orElse(null);
        if (user != null && !user.isEmailVerified()) {
            throw new UnauthorizedException(
                    ApiErrorCode.ERR_EMAIL_NOT_VERIFIED, "Please confirm your email before signing in.");
        }

        String secretHash = calculateSecretHash(clientId, clientSecret, request.getEmail());

        AdminInitiateAuthRequest authRequest = AdminInitiateAuthRequest.builder()
                .authFlow(AuthFlowType.ADMIN_NO_SRP_AUTH)
                .clientId(clientId)
                .userPoolId(getUserPoolIdFromConfig())
                .authParameters(Map.of(
                        "USERNAME", request.getEmail(),
                        "PASSWORD", request.getPassword(),
                        "SECRET_HASH", secretHash))
                .build();

        try {
            AdminInitiateAuthResponse authResponse = cognitoClient.adminInitiateAuth(authRequest);
            AuthenticationResultType result = authResponse.authenticationResult();
            // A password failure or incomplete MFA/password challenge never authorizes cleanup.
            if (result == null
                    || result.accessToken() == null
                    || result.accessToken().isBlank()) {
                throw invalidCredentials();
            }
            if (user == null) {
                // Invalid credentials never take the signup lock. A signup that commits while
                // authentication is in flight is protected by the helper's fresh local checks.
                userRepository.lockSlugAllocation();
                deleteCognitoUserIfOrphaned(request.getEmail());
                throw invalidCredentials();
            }

            JwtResponseDto tokens = toJwtResponse(result);
            tokens.setDisplayName(
                    new JwtResponseDto.DisplayName(user.getFirstName(), user.getLastName(), user.getProfileImageKey()));
            return tokens;
        } catch (UserNotFoundException | NotAuthorizedException | UserNotConfirmedException e) {
            throw new UnauthorizedException(ApiErrorCode.ERR_UNAUTHORIZED, "User not found or invalid credentials.");
        }
    }

    private void requireUnusedEmail(String email) {
        if (userRepository.existsByEmailIgnoreCase(email)) throw duplicateAccount();
    }

    private BadRequestException duplicateAccount() {
        return new BadRequestException(
                ApiErrorCode.ERR_EMAIL_ALREADY_ASSOCIATED_WITH_ANOTHER_ACCOUNT,
                "This email is already associated with an account.");
    }

    private UnauthorizedException invalidCredentials() {
        return new UnauthorizedException(ApiErrorCode.ERR_UNAUTHORIZED, "User not found or invalid credentials.");
    }

    private SignUpResponse signUpWithOrphanRecovery(SignUpRequest request) {
        try {
            return cognitoClient.signUp(request);
        } catch (UsernameExistsException duplicate) {
            if (!deleteCognitoUserIfOrphaned(request.username())) throw duplicateAccount();
            try {
                return cognitoClient.signUp(request);
            } catch (UsernameExistsException stillExists) {
                throw duplicateAccount();
            }
        }
    }

    /** Caller holds the signup-allocation lock; deletion targets only the provider's canonical username. */
    private boolean deleteCognitoUserIfOrphaned(String email) {
        try {
            AdminGetUserResponse identity = cognitoClient.adminGetUser(AdminGetUserRequest.builder()
                    .userPoolId(userPoolId)
                    .username(email)
                    .build());
            String subject = identity.userAttributes().stream()
                    .filter(attribute -> "sub".equals(attribute.name()))
                    .map(AttributeType::value)
                    .findFirst()
                    .orElse(null);
            UUID userId;
            try {
                userId = UUID.fromString(subject);
            } catch (IllegalArgumentException | NullPointerException invalidSubject) {
                throw new InternalException(
                        ApiErrorCode.ERR_INTERNAL_SERVER_ERROR, "Cognito returned an invalid user identity");
            }
            if (identity.username() == null || identity.username().isBlank()) {
                throw new InternalException(
                        ApiErrorCode.ERR_INTERNAL_SERVER_ERROR, "Cognito returned an invalid user identity");
            }
            String identityEmail = identity.userAttributes().stream()
                    .filter(attribute -> "email".equals(attribute.name()))
                    .map(AttributeType::value)
                    .findFirst()
                    .orElse(email);
            if (userRepository.existsById(userId)
                    || userRepository.existsByEmailIgnoreCase(email)
                    || userRepository.existsByEmailIgnoreCase(identityEmail)) return false;
            cognitoClient.adminDeleteUser(AdminDeleteUserRequest.builder()
                    .userPoolId(userPoolId)
                    .username(identity.username())
                    .build());
            return true;
        } catch (UserNotFoundException alreadyAbsent) {
            return true;
        } catch (SdkException unavailable) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Could not reconcile the account. Please try again.", unavailable);
        }
    }

    /**
     * Exchanges a Cognito refresh token for a new token set, supporting refresh-token rotation.
     *
     * @param refreshToken refresh token issued by Cognito
     * @return new ID and access tokens, expiry and any rotated refresh token
     * @throws UnauthorizedException if Cognito rejects the token as invalid, expired or reused
     */
    public JwtResponseDto refresh(String refreshToken) {
        GetTokensFromRefreshTokenRequest request = GetTokensFromRefreshTokenRequest.builder()
                .clientId(clientId)
                .clientSecret(clientSecret)
                .refreshToken(refreshToken)
                .build();

        try {
            return toJwtResponse(
                    cognitoClient.getTokensFromRefreshToken(request).authenticationResult());
        } catch (NotAuthorizedException | UserNotFoundException | RefreshTokenReuseException e) {
            throw new UnauthorizedException(ApiErrorCode.ERR_UNAUTHORIZED, "Invalid or expired refresh token.");
        }
    }

    private JwtResponseDto toJwtResponse(AuthenticationResultType result) {
        return JwtResponseDto.builder()
                .accessToken(result.accessToken())
                .idToken(result.idToken())
                .refreshToken(result.refreshToken())
                .expiresIn(result.expiresIn().longValue())
                .tokenType(result.tokenType())
                .build();
    }

    @Value("${cognito.user-pool-id}")
    private String userPoolId;

    /**
     * Retrieves the Cognito user pool ID from the configuration.
     *
     * @return The user pool ID.
     */
    private String getUserPoolIdFromConfig() {
        return userPoolId;
    }

    /**
     * Calculates the HMAC-SHA256 secret hash required by AWS Cognito for clients with a secret.
     *
     * @param userPoolClientId The Cognito client ID.
     * @param userPoolClientSecret The Cognito client secret.
     * @param userName The username (email).
     * @return The base64 encoded secret hash.
     * @throws InternalException if an error occurs during hash calculation.
     */
    public String calculateSecretHash(String userPoolClientId, String userPoolClientSecret, String userName) {
        final String HMAC_SHA256_ALGORITHM = "HmacSHA256";
        SecretKeySpec signingKey =
                new SecretKeySpec(userPoolClientSecret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256_ALGORITHM);
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256_ALGORITHM);
            mac.init(signingKey);
            mac.update(userName.getBytes(StandardCharsets.UTF_8));
            byte[] rawHmac = mac.doFinal(userPoolClientId.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(rawHmac);
        } catch (Exception e) {
            throw new InternalException(ApiErrorCode.ERR_INTERNAL_SERVER_ERROR, "Error calculating secret hash", e);
        }
    }
}
