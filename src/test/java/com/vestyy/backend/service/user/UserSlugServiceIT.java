package com.vestyy.backend.service.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.vestio.common.error.BadRequestException;
import com.vestyy.backend.dto.auth.SignupRequestDto;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.service.auth.AuthService;
import com.vestyy.backend.service.common.AbstractServiceIT;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminDeleteUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SignUpRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SignUpResponse;

class UserSlugServiceIT extends AbstractServiceIT {
    @Autowired
    private AuthService auth;

    private void signup(String firstName, String lastName, String email) {
        SignupRequestDto request = new SignupRequestDto();
        request.setFirstName(firstName);
        request.setLastName(lastName);
        request.setEmail(email);
        request.setPassword("Password123!");
        auth.signup(request);
    }

    @Test
    void allocatesBareNameThenNumericSuffixesAndKeepsSlugsStable() {
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenAnswer(invocation -> SignUpResponse.builder()
                        .userSub(UUID.randomUUID().toString())
                        .build());
        signup("Jane", "Doe", "jane1@example.com");
        signup("Jane", "Doe", "jane2@example.com");
        signup("Jane", "Doe", "jane3@example.com");
        assertThat(userRepository.findByEmail("jane1@example.com").orElseThrow().getSlug())
                .isEqualTo("jane-doe");
        assertThat(userRepository.findByEmail("jane2@example.com").orElseThrow().getSlug())
                .isEqualTo("jane-doe-2");
        User third = userRepository.findByEmail("jane3@example.com").orElseThrow();
        assertThat(third.getSlug()).isEqualTo("jane-doe-3");
        third.setFirstName("Changed");
        userRepository.saveAndFlush(third);
        assertThat(userRepository.findById(third.getId()).orElseThrow().getSlug())
                .isEqualTo("jane-doe-3");
    }

    @Test
    void simultaneousRegistrationsWithTheSameNameGetDifferentSlugs() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        when(cognitoClient.signUp(any(SignUpRequest.class))).thenAnswer(invocation -> {
            return SignUpResponse.builder()
                    .userSub(UUID.randomUUID().toString())
                    .build();
        });
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Callable<Void>> jobs = List.of(
                    () -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        signup("Concurrent", "Seller", "concurrent1@example.com");
                        return null;
                    },
                    () -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        signup("Concurrent", "Seller", "concurrent2@example.com");
                        return null;
                    });
            for (Future<Void> future : executor.invokeAll(jobs, 20, TimeUnit.SECONDS)) {
                future.get();
            }
        }
        assertThat(userRepository.findAllByEmailIn(List.of("concurrent1@example.com", "concurrent2@example.com")))
                .extracting(user -> user.getSlug())
                .containsExactlyInAnyOrder("concurrent-seller", "concurrent-seller-2");
    }

    @Test
    void concurrentSignupsForTheSameEmailCreateOneIdentityAndNeverDeleteIt() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        UUID id = UUID.randomUUID();
        when(cognitoClient.signUp(any(SignUpRequest.class)))
                .thenReturn(SignUpResponse.builder().userSub(id.toString()).build());
        Callable<String> job = () -> {
            start.await(10, TimeUnit.SECONDS);
            try {
                signup("Concurrent", "Same", "same-email@example.com");
                return "created";
            } catch (BadRequestException duplicate) {
                return "duplicate";
            }
        };
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<String>> outcomes = executor.invokeAll(List.of(job, job), 20, TimeUnit.SECONDS);
            assertThat(List.of(outcomes.get(0).get(), outcomes.get(1).get()))
                    .containsExactlyInAnyOrder("created", "duplicate");
        }
        verify(cognitoClient, times(1)).signUp(any(SignUpRequest.class));
        verify(cognitoClient, never()).adminDeleteUser(any(AdminDeleteUserRequest.class));
        assertThat(userRepository
                        .findByEmail("same-email@example.com")
                        .orElseThrow()
                        .getId())
                .isEqualTo(id);
    }
}
