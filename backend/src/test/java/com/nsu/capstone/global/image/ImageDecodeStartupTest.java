package com.nsu.capstone.global.image;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 어긋난 설정으로는 서버를 띄우지 않는다(ADR event_stage_plan/00 D5, S1). */
class ImageDecodeStartupTest {

    private final ApplicationContextRunner server =
            new ApplicationContextRunner().withUserConfiguration(ImageDecodeConfig.class);

    /** 자리가 0개면 서버는 떠 있는데 모든 올리기가 503이 된다. */
    @ParameterizedTest
    @ValueSource(strings = {"image-decode.slots=0", "image-decode.slot-wait=PT-1S"})
    void 디코딩_자리_설정이_잘못되면_뜨지_않는다(String setting) {
        server.withPropertyValues(setting)
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining(setting.substring(0, setting.indexOf('='))));
    }
}
