package com.nsu.capstone.global.image;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** 어긋난 설정으로는 서버를 띄우지 않는다(ADR event_stage_plan/00 D5, S1). */
class ImageDecodeStartupTest {

    private final ApplicationContextRunner server =
            new ApplicationContextRunner().withUserConfiguration(ImageDecodeConfig.class);

    /** 옛 키를 남겨 두면 낮춰 둔 값이 조용히 기본값 2로 바뀐다. 서버를 띄우지 않고 새 키 이름을 알린다(ADR D5, S2). */
    @ParameterizedTest
    @ValueSource(strings = {"profile-image.decode-slots", "profile-image.decode-slot-wait"})
    void 옛_속성_키가_남아_있으면_새_키를_알리며_뜨지_않는다(String oldKey) {
        String newKey = oldKey.replace("profile-image.decode-slot", "image-decode.slot");

        server.withPropertyValues(oldKey + "=1")
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining(oldKey)
                        .hasMessageContaining(newKey));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROFILE_IMAGE_DECODE_SLOTS", "PROFILE_IMAGE_DECODE_SLOT_WAIT"})
    void 옛_환경_변수가_남아_있어도_뜨지_않는다(String variable) {
        server.withInitializer(context -> context.getEnvironment()
                        .getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource("test-env", Map.of(variable, "1"))))
                .run(started -> assertThat(started).hasFailed().getFailure().hasMessageContaining("image-decode.slot"));
    }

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
