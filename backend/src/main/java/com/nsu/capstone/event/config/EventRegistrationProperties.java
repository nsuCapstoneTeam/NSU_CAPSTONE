package com.nsu.capstone.event.config;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 행사 등록 설정(03 행사 API §5.3.1). dbTimeout은 등록의 SQL 문장 하나가 DB에서 기다리거나
 * 실행할 수 있는 시간의 상한이다. 같은 멱등 키의 처리 중인 요청을 기다리는 시간도 여기에 든다.
 */
@ConfigurationProperties(prefix = "event.registration")
public record EventRegistrationProperties(
        @DefaultValue("3s") Duration dbTimeout) {

    public EventRegistrationProperties {
        Objects.requireNonNull(dbTimeout, "event.registration.db-timeout must be configured");
        // 1ms 미만은 toMillis()가 0이 되고, PostgreSQL에서 0ms는 상한을 끈다는 뜻이다.
        if (dbTimeout.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("event.registration.db-timeout은 1ms 이상이어야 한다(현재 " + dbTimeout + ")");
        }
        // 이 값은 잠금 대기 상한이기도 해서 전역 문장 상한보다 짧아야 한다(docs/adr/db_timeouts/00 Decision 2).
        if (dbTimeout.compareTo(Duration.ofSeconds(5)) > 0) {
            throw new IllegalArgumentException("event.registration.db-timeout은 5초 이하여야 한다(현재 " + dbTimeout + ")");
        }
    }
}
