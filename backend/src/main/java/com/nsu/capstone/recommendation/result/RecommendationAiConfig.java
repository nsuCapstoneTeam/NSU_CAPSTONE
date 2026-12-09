package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.aiserver.AiServerAuth;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/** 추천 결과 모듈의 설정을 읽고 AI 곡 검색의 빈을 조립한다(application.properties를 고치지 않는다). */
@Configuration(proxyBeanMethods = false)
@PropertySource({
    "classpath:config/recommendation-ai.properties",
    "classpath:config/recommendation-quota.properties",
    "classpath:config/recommendation-lock.properties"
})
@EnableConfigurationProperties({
    AiSearchProperties.class,
    GenerationQuotaProperties.class,
    GenerationLockProperties.class,
    InstantSearchProperties.class
})
class RecommendationAiConfig {

    @Bean
    AiMusicSearch aiMusicSearch(AiSearchProperties properties, AiServerAuth auth) {
        return AiMusicSearch.create(properties, auth);
    }
}
