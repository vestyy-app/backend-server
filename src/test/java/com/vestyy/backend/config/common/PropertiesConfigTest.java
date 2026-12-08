package com.vestyy.backend.config.common;

import com.vestyy.backend.config.asset.ImageUploadProperties;
import com.vestyy.backend.config.common.PropertiesConfig;
import com.vestyy.backend.config.email.EmailProperties;
import com.vestyy.backend.config.infrastructure.AwsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;

class PropertiesConfigTest {

    @Test
    void discoversAndBindsPropertiesFromTheApplicationPackage() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesConfig.class)
                .withPropertyValues(
                        "app.image-upload.max-file-size=2MB",
                        "app.image-upload.allowed-extensions=png,webp",
                        "app.email.enabled=true",
                        "app.email.function-name=test-email:live",
                        "aws.region=ca-central-1")
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(ImageUploadProperties.class)
                            .hasSingleBean(EmailProperties.class)
                            .hasSingleBean(AwsProperties.class);
                    ImageUploadProperties images = context.getBean(ImageUploadProperties.class);
                    assertThat(images.maxFileSize()).isEqualTo(DataSize.ofMegabytes(2));
                    assertThat(images.allowedExtensions()).containsExactlyInAnyOrder("png", "webp");
                    EmailProperties email = context.getBean(EmailProperties.class);
                    assertThat(email.enabled()).isTrue();
                    assertThat(email.functionName()).isEqualTo("test-email:live");
                    assertThat(context.getBean(AwsProperties.class).region()).isEqualTo("ca-central-1");
                });
    }
}
