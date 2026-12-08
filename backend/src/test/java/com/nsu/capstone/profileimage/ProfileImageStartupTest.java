package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 어긋난 설정으로는 서버를 띄우지 않는다(ADR profile_image/00 O1). Hikari connection-timeout은 기본 30초다. */
class ProfileImageStartupTest {

    private final ApplicationContextRunner server = new ApplicationContextRunner()
            .withUserConfiguration(ProfileImageConfig.class)
            .withBean(ProfileImageTable.class, () -> mock(ProfileImageTable.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(DataSource.class, HikariDataSource::new);

    @ParameterizedTest
    @ValueSource(strings = {"PT1M", "PT10M"})
    void 서명_기간이_1분에서_10분이면_뜬다(String ttl) {
        server.withPropertyValues("profile-image.url-ttl=" + ttl)
                .run(started -> assertThat(started).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT59S", "PT10M1S", "PT11M"})
    void 서명_기간이_범위를_벗어나면_뜨지_않는다(String ttl) {
        server.withPropertyValues("profile-image.url-ttl=" + ttl).run(started -> assertThat(started)
                .hasFailed()
                .getFailure()
                .hasMessageContaining("profile-image.url-ttl"));
    }
}
