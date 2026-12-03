package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.FlywayOnApplicationPoolConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 앱 연결 풀 마이그레이션 테스트가 개발자 환경에 적힌 다른 DB를 고치지 못한다. 주소는 아무것도 듣지 않는 포트다. */
class FlywayOnApplicationPoolGuardTest {

    @Test
    void Flyway_연결_설정이_따로_있으면_접속하기_전에_시작에_실패한다() {
        new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class))
                .withUserConfiguration(FlywayOnApplicationPoolConfiguration.class)
                .withPropertyValues(
                        "spring.datasource.url=jdbc:postgresql://localhost:1/app",
                        "spring.flyway.url=jdbc:postgresql://localhost:1/external")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .rootCause()
                            .hasMessageContaining("Flyway가 앱 연결 풀이 아닌 DataSource를 골랐다");
                });
    }
}
