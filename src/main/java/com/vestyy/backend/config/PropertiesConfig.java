package com.vestyy.backend.config;

import com.vestyy.backend.config.properties.ImageUploadProperties;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan(basePackageClasses = ImageUploadProperties.class)
public class PropertiesConfig {
}
