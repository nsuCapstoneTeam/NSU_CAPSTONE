package com.nsu.capstone.global.aiserver;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Slf4j
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/ai-server.properties")
@EnableConfigurationProperties(AiServerProperties.class)
class AiServerConfig {

    @Bean
    AiServerAuth aiServerAuth(AiServerProperties properties) {
        if (properties.serviceToken().isEmpty()) {
            log.warn("AI 서버 서비스 토큰이 없다. AI 요청에 Authorization 머리글을 붙이지 않는다. 시연 서버라면 RECOMMENDATION_AI_SERVICE_TOKEN을 넣는다");
        } else {
            log.info("AI 서버 서비스 토큰을 설정했다. AI 요청마다 Authorization 머리글을 붙인다");
        }
        return new AiServerAuth(properties.serviceToken());
    }
}
