package com.vestyy.backend.config.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.vestio.common.publisher.AppSyncEventsPublisher;
import io.awspring.cloud.parameterstore.ParameterStorePropertySource;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.GetParametersByPathRequest;
import software.amazon.awssdk.services.ssm.model.GetParametersByPathResponse;
import software.amazon.awssdk.services.ssm.model.Parameter;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class EventsConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EventsConfig.class)
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withPropertyValues("aws.region=ca-central-1");

    @Test
    void createsSingletonPublisherFromProdLaunchTemplateEnvironment() throws Exception {
        PropertySource<?> base = new YamlPropertySourceLoader()
                .load("base", new FileSystemResource("src/main/resources/application.yaml"))
                .getFirst();
        runner.withInitializer(context -> {
                    context.getEnvironment().setActiveProfiles("prod");
                    context.getEnvironment().getPropertySources().addLast(base);
                    context.getEnvironment()
                            .getPropertySources()
                            .addFirst(new SystemEnvironmentPropertySource(
                                    "launchTemplate",
                                    Map.of(
                                            "APPSYNC_EVENTS_HTTP_ENDPOINT", "https://appsync.vestyy.com/event",
                                            "APPSYNC_EVENTS_REGION", "ca-central-1")));
                })
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AppSyncEventsPublisher.class);
                    assertThat(context.getEnvironment().getProperty("APPSYNC_EVENTS_HTTP_ENDPOINT"))
                            .isEqualTo("https://appsync.vestyy.com/event");
                    assertThat(context.getEnvironment()
                                    .getProperty("spring.cloud.aws.parameterstore.enabled", Boolean.class))
                            .isFalse();
                    assertThat(context.getBean(AppSyncEventsPublisher.class))
                            .isSameAs(context.getBean(AppSyncEventsPublisher.class));
                });
    }

    @Test
    void failsAtStartupWhenEndpointIsMissing() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void localYamlImportsDevParameterPathAndResolvesPublisher() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        PropertySource<?> base = loader.load("base", new FileSystemResource("src/main/resources/application.yaml"))
                .getFirst();
        PropertySource<?> local = loader.load(
                        "local", new FileSystemResource("src/main/resources/application-local.yaml"))
                .getFirst();
        String location = (String) local.getProperty("spring.config.import[0]");
        assertThat(location).startsWith("aws-parameterstore:");

        SsmClient ssm = mock(SsmClient.class);
        when(ssm.getParametersByPath(any(GetParametersByPathRequest.class))).thenAnswer(invocation -> {
            GetParametersByPathRequest request = invocation.getArgument(0);
            assertThat(request.path()).isEqualTo("/DEV/");
            return GetParametersByPathResponse.builder()
                    .parameters(
                            Parameter.builder()
                                    .name("/DEV/APPSYNC_EVENTS_HTTP_ENDPOINT")
                                    .value("https://dev.appsync.vestyy.com/event")
                                    .build(),
                            Parameter.builder()
                                    .name("/DEV/APPSYNC_EVENTS_REGION")
                                    .value("ca-central-1")
                                    .build())
                    .build();
        });
        ParameterStorePropertySource parameters =
                new ParameterStorePropertySource(location.substring("aws-parameterstore:".length()), ssm);
        parameters.init();

        runner.withInitializer(context -> {
                    MutablePropertySources sources = context.getEnvironment().getPropertySources();
                    sources.addLast(base);
                    sources.addFirst(local);
                    sources.addFirst(parameters);
                })
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AppSyncEventsPublisher.class);
                    assertThat(context.getEnvironment()
                                    .getProperty("spring.cloud.aws.parameterstore.enabled", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("spring.cloud.aws.parameterstore.region"))
                            .isNotBlank();
                    assertThat(context.getEnvironment().getProperty("APPSYNC_EVENTS_HTTP_ENDPOINT"))
                            .isEqualTo("https://dev.appsync.vestyy.com/event");
                });
    }
}
