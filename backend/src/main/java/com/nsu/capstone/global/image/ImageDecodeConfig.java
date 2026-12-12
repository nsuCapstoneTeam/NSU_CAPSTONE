package com.nsu.capstone.global.image;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.env.Environment;

/** 디코딩 자리 빈을 하나만 만든다. 설정 파일은 이 클래스가 읽는다. */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/image-decode.properties")
@EnableConfigurationProperties(ImageDecodeProperties.class)
class ImageDecodeConfig {

    @Bean
    DecodeSlots decodeSlots(ImageDecodeProperties properties) {
        return new DecodeSlots(properties.slots(), properties.slotWait());
    }

    /** 어긋난 설정으로는 서버를 띄우지 않는다. 자리가 0개면 서버는 떠 있는데 모든 올리기가 503이 된다. */
    @Bean
    SmartInitializingSingleton imageDecodeSettingsAreSafe(ImageDecodeProperties properties, Environment environment) {
        return () -> {
            // 옛 키가 남아 있으면 낮춰 둔 값이 조용히 기본값으로 바뀐다. 속성 파일과 환경 변수(PROFILE_IMAGE_DECODE_SLOTS 등) 모두 잡는다
            requireNoOldKey(environment, "profile-image.decode-slots", "image-decode.slots");
            requireNoOldKey(environment, "profile-image.decode-slot-wait", "image-decode.slot-wait");
            if (properties.slots() < 1) {
                throw new IllegalStateException("image-decode.slots는 1 이상이어야 한다: " + properties.slots());
            }
            if (properties.slotWait().isNegative()) {
                throw new IllegalStateException("image-decode.slot-wait는 음수일 수 없다: " + properties.slotWait());
            }
        };
    }

    private static void requireNoOldKey(Environment environment, String oldKey, String newKey) {
        if (environment.containsProperty(oldKey)) {
            throw new IllegalStateException("옛 설정 키 " + oldKey + "가 남아 있다. " + newKey + "로 바꿔야 한다");
        }
    }
}
