package com.vestyy.backend.flow.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.auth.AuthService;
import com.vestyy.backend.service.common.AbstractServiceIT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.services.cognitoidentityprovider.model.*;

/** Uses real HTTP so container ERROR dispatches run through the security chain. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SignupFlowIT.FailingEndpoint.class)
class SignupFlowIT extends AbstractServiceIT {
    @Autowired
    private AuthService authService;

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> signup(String email) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/signup"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("""
                                        {"firstName":"Test","lastName":"User","email":"%s","password":"Password123!"}
                                        """.formatted(email)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void cognitoOnlyDuplicateIsRecreatedBeforeTheLocalUserIsSaved() throws Exception {
        UUID oldId = UUID.randomUUID(), newId = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(UsernameExistsException.builder()
                        .message("User already exists")
                        .build())
                .thenReturn(SignUpResponse.builder().userSub(newId.toString()).build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(AdminGetUserResponse.builder()
                        .username("canonical-orphan")
                        .userAttributes(
                                AttributeType.builder()
                                        .name("sub")
                                        .value(oldId.toString())
                                        .build(),
                                AttributeType.builder()
                                        .name("email")
                                        .value("cognito-only@example.com")
                                        .build())
                        .build());
        HttpResponse<String> response = signup("cognito-only@example.com");
        assertEquals(200, response.statusCode());
        User user = userRepository.findByEmail("cognito-only@example.com").orElseThrow();
        assertEquals(newId, user.getId());
        assertFalse(user.isEmailVerified());
        assertTrue(userRepository.findById(oldId).isEmpty());
        verify(cognitoClient)
                .adminDeleteUser(AdminDeleteUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username("canonical-orphan")
                        .build());
        verify(cognitoClient, times(2)).signUp(any(SignUpRequest.class));
    }

    @Test
    void authenticatedOrphanLoginRemovesIdentityAndReturnsNoTokens() throws Exception {
        String email = "orphan-http-login@example.com";
        when(cognitoClient.adminInitiateAuth(any(AdminInitiateAuthRequest.class)))
                .thenReturn(AdminInitiateAuthResponse.builder()
                        .authenticationResult(AuthenticationResultType.builder()
                                .accessToken("never-returned-access")
                                .idToken("never-returned-id")
                                .refreshToken("never-returned-refresh")
                                .expiresIn(3600)
                                .build())
                        .build());
        when(cognitoClient.adminGetUser(any(AdminGetUserRequest.class)))
                .thenReturn(AdminGetUserResponse.builder()
                        .username("http-orphan")
                        .userAttributes(
                                AttributeType.builder()
                                        .name("sub")
                                        .value(UUID.randomUUID().toString())
                                        .build(),
                                AttributeType.builder()
                                        .name("email")
                                        .value(email)
                                        .build())
                        .build());
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("""
                        {"email":"orphan-http-login@example.com","password":"Password123!"}
                        """))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, response.statusCode());
        assertTrue(response.body().contains("ERR_UNAUTHORIZED"));
        assertFalse(response.body().contains("never-returned"));
        verify(cognitoClient)
                .adminDeleteUser(AdminDeleteUserRequest.builder()
                        .userPoolId("ca-central-1_test")
                        .username("http-orphan")
                        .build());
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }

    @Test
    void databaseDuplicateIsCaseInsensitiveAndNeverCallsCognito() throws Exception {
        for (String email : new String[] {TEST_EMAIL, TEST_EMAIL.toUpperCase()}) {
            HttpResponse<String> response = signup(email);
            assertEquals(400, response.statusCode());
            assertTrue(response.body().contains("ERR_EMAIL_ALREADY_ASSOCIATED_WITH_ANOTHER_ACCOUNT"));
        }
        verifyNoInteractions(cognitoClient);
    }

    @Test
    void unexpectedErrorsKeepTheirServerStatusAndProtectedPathsStayProtected() throws Exception {
        HttpResponse<String> failure = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/test/unexpected-error"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(500, failure.statusCode());
        for (String path : new String[] {"/error", "/api/profile"}) {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, response.statusCode());
        }
    }

    @RestController
    static class FailingEndpoint {
        @GetMapping("/api/test/unexpected-error")
        public void fail() {
            throw new IllegalStateException("Test failure");
        }
    }

    @Test
    @Transactional
    void signupUsesUserIdAsPrimaryKeyForAuthenticatedRequests() {
        String userId = UUID.randomUUID().toString();
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("Cognito");
        request.setLastName("User");
        request.setEmail("userId@example.com");
        request.setPassword("Password123!");
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenReturn(SignUpResponse.builder().userSub(userId).build());

        authService.signup(request);
        setupSecurityContext(userId);
        UserContext context = new UserContext(userRepository);
        assertEquals(UUID.fromString(userId), context.getCurrentUser().getId());
        assertEquals("userId@example.com", context.getCurrentUserEmail());
    }
}
