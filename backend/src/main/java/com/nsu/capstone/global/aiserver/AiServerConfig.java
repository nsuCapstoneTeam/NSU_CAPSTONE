package com.nsu.capstone.global.aiserver;

import com.nsu.capstone.global.logging.LogSafetyListener;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.env.Environment;

@Slf4j
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/ai-server.properties")
@EnableConfigurationProperties(AiServerProperties.class)
class AiServerConfig {

    @Bean
    AiServerAuth aiServerAuth(AiServerProperties properties, Environment environment) {
        // 로컬 로그 모드는 JDK가 Authorization 머리글을 찍는 옵션을 막는 장치를 끈다(§8.1).
        if (!properties.serviceToken().isEmpty() && LogSafetyListener.isLocalMode(environment)) {
            throw new IllegalStateException(
                    "로컬 로그 모드에서는 AI 서버 서비스 토큰을 쓰지 않는다. LOG_LOCAL_MODE나 RECOMMENDATION_AI_SERVICE_TOKEN 중 하나를 비운다");
        }
        if (properties.serviceToken().isEmpty()) {
            log.warn(
                    "AI 서버 서비스 토큰이 없다. AI 요청에 Authorization 머리글을 붙이지 않는다. 시연 서버라면 RECOMMENDATION_AI_SERVICE_TOKEN을 넣는다");
        } else {
            log.info("AI 서버 서비스 토큰을 설정했다. AI 요청마다 Authorization 머리글을 붙인다");
        }
        return new AiServerAuth(properties.serviceToken());
    }
}
