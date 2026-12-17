package com.vestyy.backend.config.email;

import com.vestyy.backend.config.infrastructure.AwsProperties;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaAsyncClient;

@Configuration(proxyBeanMethods = false)
public class EmailConfig {
    @Bean
    @Lazy
    public LambdaAsyncClient emailLambdaAsyncClient(AwsProperties properties) {
        return LambdaAsyncClient.builder()
                .region(Region.of(properties.region()))
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(Duration.ofSeconds(5))
                        .apiCallAttemptTimeout(Duration.ofSeconds(3))
                        .build())
                .build();
    }
}
