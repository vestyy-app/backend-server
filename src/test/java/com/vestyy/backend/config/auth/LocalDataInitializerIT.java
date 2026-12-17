package com.vestyy.backend.config.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.service.common.AbstractServiceIT;
import com.vestyy.backend.service.user.UserSlugService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;

class LocalDataInitializerIT extends AbstractServiceIT {
    @Autowired
    private UserSlugService slugs;

    @Autowired
    private PlatformTransactionManager transactions;

    private LocalDataInitializer initializer;

    @BeforeEach
    void configureInitializer() {
        initializer = new LocalDataInitializer(userRepository, slugs, transactions, cognitoClient);
        ReflectionTestUtils.setField(initializer, "userPoolId", "test-pool");
        when(cognitoClient.adminGetUser(ArgumentMatchers.<Consumer<AdminGetUserRequest.Builder>>any()))
                .thenAnswer(invocation -> {
                    AdminGetUserRequest.Builder builder = AdminGetUserRequest.builder();
                    Consumer<AdminGetUserRequest.Builder> configure = invocation.getArgument(0);
                    configure.accept(builder);
                    String email = builder.build().username();
                    return AdminGetUserResponse.builder()
                            .username(email)
                            .userStatus(UserStatusType.CONFIRMED)
                            .userAttributes(AttributeType.builder()
                                    .name("sub")
                                    .value(cognitoId(email).toString())
                                    .build())
                            .build();
                });
    }

    private UUID cognitoId(String email) {
        return UUID.nameUUIDFromBytes(email.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void seedsRequiredUniqueSlugsAndPreservesThemOnRestart() {
        userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .email("collision@example.com")
                .firstName("Other")
                .lastName("Seller")
                .slug("admin-dev")
                .build());

        initializer.run();
        User admin = userRepository.findByEmail("admin@example.com").orElseThrow();
        assertThat(admin.getId()).isEqualTo(cognitoId("admin@example.com"));
        assertThat(admin.getSlug()).isEqualTo("admin-dev-2");
        assertThat(admin.isEmailVerified()).isTrue();
        List<String> emails = List.of(
                "admin@example.com",
                "admin2@example.com",
                "admin3@example.com",
                "admin4@example.com",
                "admin5@example.com");
        List<String> before = userRepository.findAllByEmailIn(emails).stream()
                .map(User::getSlug)
                .sorted()
                .toList();
        assertThat(before).hasSize(5).doesNotHaveDuplicates().doesNotContainNull();

        initializer.run();
        assertThat(userRepository.findAllByEmailIn(emails).stream()
                        .map(User::getSlug)
                        .sorted()
                        .toList())
                .isEqualTo(before);
        assertThat(userRepository.findByEmail("admin@example.com").orElseThrow().getId())
                .isEqualTo(admin.getId());
    }

    @Test
    void rejectsAnExistingUserWithDifferentCognitoIdWithoutChangingItsSlug() {
        User existing = userRepository.saveAndFlush(User.builder()
                .id(UUID.randomUUID())
                .email("admin@example.com")
                .firstName("Existing")
                .lastName("Admin")
                .slug("existing-admin")
                .build());

        assertThatThrownBy(() -> initializer.run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Dev user ID does not match its Cognito account");
        User saved = userRepository.findById(existing.getId()).orElseThrow();
        assertThat(saved.getSlug()).isEqualTo("existing-admin");
        assertThat(saved.isEmailVerified()).isFalse();
    }
}
