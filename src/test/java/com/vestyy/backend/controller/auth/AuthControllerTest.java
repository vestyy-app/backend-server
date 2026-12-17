package com.vestyy.backend.controller.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestio.common.error.UnauthorizedException;
import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.dto.auth.JwtResponseDto;
import com.vestyy.backend.dto.auth.LoginRequestDto;
import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.service.auth.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

public class AuthControllerTest extends AbstractControllerTest {

    @MockitoBean
    private AuthService authService;

    @Test
    void forgotPasswordReturnsEmailNotFoundForUnknownAccounts() throws Exception {
        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"missing@example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("ERR_EMAIL_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Your email wasn't found."));
    }

    @Test
    void resetPasswordReturnsEmailNotFoundForUnknownAccounts() throws Exception {
        mockMvc.perform(
                        post("/api/auth/reset-password")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"missing@example.com\",\"pin\":\"123456\",\"newPassword\":\"NewPassword123!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("ERR_EMAIL_NOT_FOUND"));
    }

    @Test
    void invalidResetCodeIsRejectedWithoutAuthentication() throws Exception {
        mockMvc.perform(
                        post("/api/auth/reset-password")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"test@example.com\",\"pin\":\"123456\",\"newPassword\":\"NewPassword123!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("ERR_INVALID_RESET_PIN"));
    }

    @Test
    void resetValidationNeverReturnsPasswordOrPinValues() throws Exception {
        String response = mockMvc.perform(
                        post("/api/auth/reset-password")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"test@example.com\",\"pin\":\"secret-pin-value\",\"newPassword\":\"secret-weak-password\"}"))
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertFalse(response.contains("secret-weak-password"));
        assertFalse(response.contains("secret-pin-value"));
    }

    @Test
    public void signupShouldReturnOk() throws Exception {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("John");
        request.setLastName("Doe");
        request.setEmail("john.doe@example.com");
        request.setPassword("Password123!");

        doNothing().when(authService).signup(any(SignupRequestDto.class));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());
    }

    @Test
    void signupRejectsUnsupportedGender() throws Exception {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("John");
        request.setLastName("Doe");
        request.setEmail("john.doe@example.com");
        request.setPassword("Password123!");
        request.setGender("OTHER");
        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    public void loginShouldReturnTokens() throws Exception {
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("john.doe@example.com");
        request.setPassword("Password123!");

        JwtResponseDto response = JwtResponseDto.builder()
                .accessToken("mock-access")
                .idToken("mock-id")
                .refreshToken("mock-refresh")
                .expiresIn(3600L)
                .tokenType("Bearer")
                .build();

        when(authService.login(any(LoginRequestDto.class))).thenReturn(response);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("mock-access"))
                .andExpect(jsonPath("$.idToken").value("mock-id"))
                .andExpect(jsonPath("$.refreshToken").value("mock-refresh"));
    }

    @Test
    public void refreshShouldReturnTokensWithoutAnAccessToken() throws Exception {
        when(authService.refresh("mock-refresh"))
                .thenReturn(JwtResponseDto.builder()
                        .accessToken("new-access")
                        .idToken("new-id")
                        .expiresIn(3600L)
                        .tokenType("Bearer")
                        .build());

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                        {"refreshToken":"mock-refresh"}
                                        """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.accessToken").value("new-access"));
    }

    @Test
    public void refreshShouldRejectExpiredTokens() throws Exception {
        when(authService.refresh("expired-refresh")).thenThrow(new UnauthorizedException("Expired refresh token."));

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                        {"refreshToken":"expired-refresh"}
                                        """))
                .andExpect(status().isUnauthorized());
    }
}
