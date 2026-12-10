package com.nsu.capstone.verification.identity;

import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.trust.profile.application.VerificationSource;
import java.time.Clock;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClient;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 실명 본인확인 모듈의 빈을 조립한다. 설정 파일은 이 클래스가 읽는다(application.properties를 고치지 않는다). 컨텍스트의 제공자 빈은 PortOne 구현 하나다.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/identity-verification.properties")
@EnableConfigurationProperties(IdentityVerificationProperties.class)
class IdentityVerificationConfig {

    private static final String REMOVED_REQUEST_LIMIT = "identity-verification.request-limit-per-hour";

    /** 없어진 설정이 남아 있으면 시작하지 않는다. 운영자가 낮춘 한도가 조용히 기본값으로 풀리지 않게 한다(ADR user_request_limit/00 9번). */
    IdentityVerificationConfig(Environment environment) {
        if (Binder.get(environment).bind(REMOVED_REQUEST_LIMIT, String.class).isBound()) {
            String message = ("%s 설정은 없어졌다. 이 설정(환경 변수 포함)을 지우고 "
                            + "user-request-limit.budgets.identity-verification.capacity와 "
                            + "user-request-limit.budgets.identity-verification.refill-every를 쓴다")
                    .formatted(REMOVED_REQUEST_LIMIT);
            // 배포 로그는 예외 메시지를 지우므로(ADR logging/00 Decision 7-4) 로그 문장으로도 남긴다.
            log.error(message);
            throw new IllegalStateException(message);
        }
    }

    @Bean
    NameCipher nameCipher(IdentityVerificationProperties properties) {
        return NameCipher.fromBase64(properties.nameEncryptionKey());
    }

    /** 공유 RestClient.Builder 빈을 주입받지 않는다. 다른 모듈이 이름 있는 빌더를 여럿 두면 주입이 모호해지고, PortOne 클라이언트가 그 설정을 물려받아서도 안 된다. */
    @Bean
    IdentityVerificationProvider identityVerificationProvider(IdentityVerificationProperties properties) {
        IdentityVerificationProperties.PortOne portone = properties.portone();
        RestClient client = PortOneIdentityVerificationProvider.restClient(
                RestClient.builder(), portone.baseUrl(), portone.connectTimeout(), portone.readTimeout());
        ChannelPolicy channelPolicy = new ChannelPolicy(
                portone.testChannel().pgProvider(), portone.testChannel().pgMerchantId(), portone.channelKey());
        return new PortOneIdentityVerificationProvider(
                client, portone.storeId(), portone.apiSecret(), new PortOneResultClassifier(channelPolicy));
    }

    @Bean
    IdentityVerificationService identityVerificationService(
            IdentityVerificationRepository repository,
            IdentityVerificationProvider provider,
            NameCipher nameCipher,
            Clock clock,
            UuidV7Generator ids,
            IdentityVerificationProperties properties) {
        IdentityVerificationSettings settings = new IdentityVerificationSettings(
                properties.portone().storeId(), properties.portone().channelKey(), properties.attemptLifetime());
        return new IdentityVerificationService(repository, provider, nameCipher, clock, ids, settings);
    }

    /** 완료 요청의 도착 시각을 컨트롤러 인자로 넣는다. 설정 클래스 안의 {@code @Bean}이라 {@code @WebMvcTest} 슬라이스에는 읽히지 않는다. */
    @Bean
    WebMvcConfigurer identityVerificationWebMvcConfigurer(Clock clock) {
        return new WebMvcConfigurer() {
            @Override
            public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                resolvers.add(new ArrivalTimeArgumentResolver(clock));
            }
        };
    }

    /** Trust Profile의 CompositeVerificationReader가 모으는 source 중 IDENTITY를 주는 것(08 §7). */
    @Bean
    VerificationSource identityVerificationSource(IdentityVerificationRepository repository) {
        return new IdentityVerificationSource(repository);
    }

    @Bean
    IdentityVerifications identityVerifications(IdentityVerificationRepository repository, NameCipher nameCipher) {
        return new IdentityVerifications(repository, nameCipher);
    }
}
