package com.nsu.capstone.global.aiserver;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/ai-server.properties")
@EnableConfigurationProperties(AiServerProperties.class)
class AiServerConfig {

    @Bean
    AiServerAuth aiServerAuth(AiServerProperties properties) {
        return new AiServerAuth(properties.serviceToken());
    }
}
