package com.vestyy.backend.service.email;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.vestio.common.event.StoreInvitationCreatedEvent;
import com.vestyy.backend.config.email.EmailProperties;
import com.vestyy.backend.event.auth.AccountCreated;
import com.vestyy.backend.event.auth.PasswordChanged;
import com.vestyy.backend.event.auth.PasswordResetPinCreated;
import com.vestyy.backend.event.auth.VerificationPinCreated;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.lambda.LambdaAsyncClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringJUnitConfig(EmailServiceIT.Config.class)
class EmailServiceIT {
    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    LambdaAsyncClient lambda;

    @Autowired
    ObjectProvider<LambdaAsyncClient> provider;

    private final AccountCreated account = new AccountCreated(UUID.randomUUID(), "jane@example.com", "Jane <&>");

    private final Logger logger = (Logger) LoggerFactory.getLogger(EmailService.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setup() {
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        reset(lambda);
        when(lambda.invoke(any(InvokeRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        InvokeResponse.builder().statusCode(202).build()));
    }

    @AfterEach
    void detachLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void invitationEmailUsesTheCorrectVariantAfterCommit() throws Exception {
        UUID id = UUID.randomUUID();
        StoreInvitationCreatedEvent existing = new StoreInvitationCreatedEvent(
                UUID.randomUUID(),
                id,
                UUID.randomUUID(),
                "Sage",
                account.userId(),
                "Nora",
                account.email(),
                account.userId(),
                "EDITOR");
        committed(existing);
        ArgumentCaptor<InvokeRequest> captured = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambda).invoke(captured.capture());
        JsonNode payload = JsonMapper.builder()
                .build()
                .readTree(captured.getValue().payload().asUtf8String());
        assertEquals("store-invitation", payload.get("type").asString());
        reset(lambda);
        when(lambda.invoke(any(InvokeRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        InvokeResponse.builder().statusCode(202).build()));
        StoreInvitationCreatedEvent signup = new StoreInvitationCreatedEvent(
                UUID.randomUUID(),
                id,
                UUID.randomUUID(),
                "Sage",
                account.userId(),
                "Nora",
                "future@example.com",
                null,
                "MANAGER");
        committed(signup);
        verify(lambda).invoke(captured.capture());
        payload = JsonMapper.builder()
                .build()
                .readTree(captured.getValue().payload().asUtf8String());
        assertEquals("store-invitation-signup", payload.get("type").asString());
    }

    @Test
    void returnsBeforeAwsCompletesAndLogsAcceptanceOnlyAfterCompletion() {
        CompletableFuture<InvokeResponse> pending = new CompletableFuture<InvokeResponse>();
        when(lambda.invoke(any(InvokeRequest.class))).thenReturn(pending);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> committed(account));
        verify(lambda).invoke(any(InvokeRequest.class));
        assertFalse(pending.isDone());
        assertLogged("requested", "welcome");
        assertFalse(
                logs.list.stream().anyMatch(event -> event.getFormattedMessage().contains("accepted")));
        pending.complete(InvokeResponse.builder().statusCode(202).build());
        assertLogged("accepted", "welcome");
        assertNoSensitiveLogs();
    }

    @Test
    void logsTypeAndUserIdForEveryEmailWithoutLoggingDeliveryArguments() {
        EmailService service = new EmailService(provider, new EmailProperties(true, "email:live"));
        UUID pinId = UUID.randomUUID();
        service.sendVerification(new VerificationPinCreated(
                pinId,
                account.userId(),
                account.email(),
                "012345",
                Instant.now().plusSeconds(600)));
        service.sendPasswordReset(new PasswordResetPinCreated(
                pinId,
                account.userId(),
                account.email(),
                "123456",
                Instant.now().plusSeconds(600)));
        service.sendPasswordChanged(new PasswordChanged(account.userId(), account.email(), pinId));
        service.sendWelcome(account);
        for (String type : new String[] {"verification", "password-reset", "password-changed", "welcome"}) {
            assertLogged("requested", type);
            assertLogged("accepted", type);
        }
        assertFalse(
                logs.list.stream().anyMatch(event -> event.getFormattedMessage().contains(pinId.toString())));
        assertNoSensitiveLogs();
    }

    @Test
    void logsAsyncFailureWithoutExceptionDetailsAndDoesNotFailCommittedSignup() {
        CompletableFuture<InvokeResponse> pending = new CompletableFuture<InvokeResponse>();
        when(lambda.invoke(any(InvokeRequest.class))).thenReturn(pending);
        assertDoesNotThrow(() -> committed(account));
        pending.completeExceptionally(new IllegalStateException(account.email() + " 012345 " + account.firstName()));
        assertLogged("failed", "welcome");
        assertFalse(
                logs.list.stream().anyMatch(event -> event.getFormattedMessage().contains("accepted")));
        assertNoSensitiveLogs();
    }

    @Test
    void rejectedInvocationIsLoggedAsFailure() {
        when(lambda.invoke(any(InvokeRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        InvokeResponse.builder().statusCode(500).build()));
        committed(account);
        assertLogged("failed", "welcome");
        assertNoSensitiveLogs();
    }

    private void assertLogged(String outcome, String type) {
        assertTrue(logs.list.stream()
                .anyMatch(event -> event.getFormattedMessage()
                        .equals("Email Lambda invocation "
                                + outcome
                                + ": type="
                                + type
                                + ", userId="
                                + account.userId())));
    }

    private void assertNoSensitiveLogs() {
        for (ILoggingEvent event : logs.list) {
            String message = event.getFormattedMessage();
            assertFalse(message.contains(account.email()));
            assertFalse(message.contains(account.firstName()));
            assertFalse(message.contains("012345"));
            assertFalse(message.contains("123456"));
            assertNull(event.getThrowableProxy());
        }
    }

    @Test
    void requestsWelcomeOnlyAfterCommitWithStableIdAndLiteralValues() {
        committed(account);
        JsonNode payload =
                JsonMapper.builder().build().readTree(capture().payload().asUtf8String());
        assertEquals("welcome", payload.path("type").asText());
        assertEquals(account.userId().toString(), payload.path("deliveryId").asText());
        assertEquals(account.firstName(), payload.path("firstName").asText());
        assertEquals(account.email(), payload.path("recipient").asText());
    }

    @Test
    void sendsVerificationWithOriginalExpiryAndPin() {
        Instant expires = Instant.now().plusSeconds(600);
        VerificationPinCreated event =
                new VerificationPinCreated(UUID.randomUUID(), account.userId(), account.email(), "012345", expires);
        committed(event);
        JsonNode payload =
                JsonMapper.builder().build().readTree(capture().payload().asUtf8String());
        assertEquals("verification", payload.path("type").asText());
        assertEquals("012345", payload.path("pin").asText());
        assertEquals(expires.toString(), payload.path("expiresAt").asText());
    }

    @Test
    void requestsPasswordEmailsThroughLambda() {
        EmailService service = new EmailService(provider, new EmailProperties(true, "email:live"));
        service.sendPasswordReset(new PasswordResetPinCreated(
                UUID.randomUUID(),
                account.userId(),
                account.email(),
                "123456",
                Instant.now().plusSeconds(600)));
        assertTrue(capture().payload().asUtf8String().contains("password-reset"));
        reset(lambda);
        when(lambda.invoke(any(InvokeRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        InvokeResponse.builder().statusCode(202).build()));
        service.sendPasswordChanged(new PasswordChanged(account.userId(), account.email(), UUID.randomUUID()));
        assertTrue(capture().payload().asUtf8String().contains("password-changed"));
    }

    @Test
    void doesNotRequestEmailOnRollbackOrWithoutTransaction() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            events.publishEvent(account);
            status.setRollbackOnly();
        });
        events.publishEvent(account);
        verifyNoInteractions(lambda);
    }

    @Test
    void invocationFailureDoesNotFailCommittedSignup() {
        when(lambda.invoke(any(InvokeRequest.class))).thenThrow(new IllegalStateException("unavailable"));
        assertDoesNotThrow(() -> committed(account));
        verify(lambda).invoke(any(InvokeRequest.class));
        assertLogged("failed", "welcome");
        assertNoSensitiveLogs();
    }

    @Test
    void disabledOrMissingFunctionDoesNotInvokeLambda() {
        new EmailService(provider, new EmailProperties(false, "email:live")).sendWelcome(account);
        new EmailService(provider, new EmailProperties(true, "")).sendWelcome(account);
        verifyNoInteractions(lambda);
    }

    private void committed(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            events.publishEvent(event);
            verifyNoInteractions(lambda);
        });
    }

    private InvokeRequest capture() {
        ArgumentCaptor<InvokeRequest> request = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambda).invoke(request.capture());
        assertEquals("email:live", request.getValue().functionName());
        assertEquals("Event", request.getValue().invocationTypeAsString());
        return request.getValue();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Config {
        @Bean
        LambdaAsyncClient lambda() {
            return mock(LambdaAsyncClient.class);
        }

        @Bean
        EmailService emailService(ObjectProvider<LambdaAsyncClient> lambda) {
            return new EmailService(lambda, new EmailProperties(true, "email:live"));
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:emailtest", "sa", ""));
        }
    }
}
