package com.nsu.capstone.demo;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.context.support.GenericApplicationContext;

/**
 * 시드 jar의 자식 JVM 시계를 테스트에서만 고정한다(ADR demo_environment/03 "시드 jar 테스트의 시계"). 이 클래스 파일 하나만 {@code -Dloader.path}로 얹으므로
 * 중첩 클래스를 두지 않는다.
 */
public final class DemoRoundSeedFixedClockMain {

    static final String NOW_PROPERTY = "demo.seed.test.now";

    private DemoRoundSeedFixedClockMain() {}

    public static void main(String[] args) {
        Clock fixed = Clock.fixed(Instant.parse(System.getProperty(NOW_PROPERTY)), ZoneId.of("Asia/Seoul"));
        System.exit(DemoRoundSeed.run(context -> ((GenericApplicationContext) context)
                .registerBean("seedTestClock", Clock.class, () -> fixed, definition -> definition.setPrimary(true))));
    }
}
