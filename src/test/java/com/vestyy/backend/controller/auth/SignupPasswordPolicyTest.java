package com.vestyy.backend.controller.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SignUpRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SignUpResponse;

class SignupPasswordPolicyTest extends AbstractControllerTest {

    @Test
    void rejectedPasswordReturnsPolicyCodeAndAllowsCorrectedSignup() throws Exception {
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenThrow(InvalidPasswordException.builder()
                        .message("Password did not conform with policy: Password must have"
                                + " symbol characters (Request ID:"
                                + " private-provider-details)")
                        .build())
                .thenReturn(SignUpResponse.builder()
                        .userSub(UUID.randomUUID().toString())
                        .build());

        String signup = """
                {"firstName":"Jane","lastName":"Doe","email":"password-policy@example.com","password":"%s"}
                """;
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signup.formatted("NoSymbol12345")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("ERR_PASSWORD_POLICY"))
                .andExpect(jsonPath("$.message")
                        .value("Use at least 12 characters, including uppercase and"
                                + " lowercase letters, a number, and a symbol (for"
                                + " example, ! or @)."))
                .andExpect(jsonPath("$.path").value("/api/auth/signup"));
        assertFalse(userRepository.existsByEmailIgnoreCase("password-policy@example.com"));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signup.formatted("NoSymbol12345!")))
                .andExpect(status().isOk());
        assertTrue(userRepository.existsByEmailIgnoreCase("password-policy@example.com"));
    }
}
