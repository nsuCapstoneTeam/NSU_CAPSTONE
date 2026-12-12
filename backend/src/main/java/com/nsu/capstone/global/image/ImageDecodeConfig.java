package com.nsu.capstone.global.image;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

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
    SmartInitializingSingleton imageDecodeSettingsAreSafe(ImageDecodeProperties properties) {
        return () -> {
            if (properties.slots() < 1) {
                throw new IllegalStateException("image-decode.slots는 1 이상이어야 한다: " + properties.slots());
            }
            if (properties.slotWait().isNegative()) {
                throw new IllegalStateException("image-decode.slot-wait는 음수일 수 없다: " + properties.slotWait());
            }
        };
    }
}
