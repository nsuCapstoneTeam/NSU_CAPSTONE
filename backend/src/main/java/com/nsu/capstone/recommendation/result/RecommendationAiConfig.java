package com.nsu.capstone.recommendation.result;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/** AI 곡 검색의 빈을 조립한다. 설정 파일은 이 클래스가 읽는다(application.properties를 고치지 않는다). */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/recommendation-ai.properties")
@EnableConfigurationProperties(AiSearchProperties.class)
class RecommendationAiConfig {

    @Bean
    AiMusicSearch aiMusicSearch(AiSearchProperties properties) {
        return AiMusicSearch.create(properties);
    }
}
