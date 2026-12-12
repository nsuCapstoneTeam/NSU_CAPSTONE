package com.nsu.capstone.artist.performancevideo;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** 공연 영상 링크 기록 예약 정리를 조립한다. */
@Configuration(proxyBeanMethods = false)
class PerformanceVideoLinkSweepConfig {

    static final String SCHEDULER = "performanceVideoLinkRecordSweepScheduler";

    /**
     * 정리 작업 전용 스레드 하나. 한 묶음이 링크 표 잠금을 3초까지 기다리고 묶음이 이어지면 길어져, 같은 스레드를 쓰는 다른 예약 작업이 밀린다.
     * defaultCandidate=false라야 Boot의 기본 taskScheduler가 그대로 만들어진다(profile_image/00과 같다).
     */
    @Bean(name = SCHEDULER, defaultCandidate = false)
    ThreadPoolTaskScheduler performanceVideoLinkRecordSweepScheduler() {
        return new ThreadPoolTaskSchedulerBuilder()
                .poolSize(1)
                .threadNamePrefix("performance-video-link-sweep-")
                .build();
    }
}
