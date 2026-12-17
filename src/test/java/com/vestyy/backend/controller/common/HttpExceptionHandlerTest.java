package com.vestyy.backend.controller.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestio.common.error.InternalException;
import com.vestio.common.error.ResourceAlreadyExistsException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestio.common.error.UnauthorizedException;
import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.service.auth.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

public class HttpExceptionHandlerTest extends AbstractControllerTest {

    @MockitoBean
    private AuthService authService;

    @Test
    public void handleResourceAlreadyExistsException() throws Exception {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName("John");
        request.setLastName("Doe");
        request.setEmail("already@exists.com");
        request.setPassword("Password123!");

        doThrow(new ResourceAlreadyExistsException(
                        ApiErrorCode.ERR_EMAIL_ALREADY_ASSOCIATED_WITH_ANOTHER_ACCOUNT, "Email exists"))
                .when(authService)
                .signup(any());

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error")
                        .value(ApiErrorCode.ERR_EMAIL_ALREADY_ASSOCIATED_WITH_ANOTHER_ACCOUNT.name()))
                .andExpect(jsonPath("$.message").value("Email exists"));
    }

    @Test
    public void handleValidationException() throws Exception {
        SignupRequestDto request = new SignupRequestDto();
        // Missing required fields if validation is present (assuming @Valid is used in controller)

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    public void handleResourceNotFoundException() throws Exception {
        doThrow(new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Not found"))
                .when(authService)
                .login(any());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@test.com\",\"password\":\"pass\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(ApiErrorCode.ERR_RESOURCE_NOT_FOUND.name()));
    }

    @Test
    public void handleUnAuthorizedException() throws Exception {
        doThrow(new UnauthorizedException(ApiErrorCode.ERR_UNAUTHORIZED, "Unauthorized"))
                .when(authService)
                .login(any());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@test.com\",\"password\":\"pass\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value(ApiErrorCode.ERR_UNAUTHORIZED.name()));
    }

    @Test
    void masksInternalMessagesFromSharedExceptions() throws Exception {
        doThrow(new InternalException(
                        ApiErrorCode.ERR_INTERNAL_SERVER_ERROR,
                        "Private database detail",
                        new IllegalStateException("Private cause")))
                .when(authService)
                .login(any());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@test.com\",\"password\":\"pass\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("ERR_INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.message").value("Internal Server Error"))
                .andExpect(jsonPath("$.path").value("/api/auth/login"));
    }
}
