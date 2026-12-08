package com.vestyy.backend.config.common;

import com.vestyy.backend.config.ConfigurationPackage;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan(basePackageClasses = ConfigurationPackage.class)
public class PropertiesConfig {
}
