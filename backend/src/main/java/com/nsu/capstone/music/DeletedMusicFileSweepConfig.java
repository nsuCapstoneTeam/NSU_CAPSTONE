package com.nsu.capstone.music;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** 삭제한 곡의 파일 정리 작업을 조립한다. 곡 쓰기 빈은 MusicConfig에 있다(ADR music_upload/09 §8). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeletedMusicFileSweepProperties.class)
class DeletedMusicFileSweepConfig {

    /**
     * 정리 작업 전용 스레드 하나. 느린 S3 호출이 다른 예약 작업(AI 등록 등)을 밀지 않게 한다. defaultCandidate=false라야 Boot의
     * 기본 taskScheduler가 그대로 만들어진다(profile_image/00과 같다).
     */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler deletedMusicFileSweepScheduler() {
        return new ThreadPoolTaskSchedulerBuilder()
                .poolSize(1)
                .threadNamePrefix("music-file-sweep-")
                .build();
    }

    @Bean
    DeletedMusicFileSweeper deletedMusicFileSweeper(
            JdbcClient jdbc,
            MusicTable table,
            PrivateObjectStore store,
            DeletedMusicFileSweepProperties properties,
            MusicProperties music) {
        return new DeletedMusicFileSweeper(
                new DeletedMusicFiles(
                        jdbc, properties.claimLease(music.storage().apiCallTimeout())),
                table,
                store,
                properties.batchSize(),
                music.storage().enabled());
    }
}
