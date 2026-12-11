package com.nsu.capstone.music;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 삭제한 곡의 파일 정리 작업 설정({@code config/music.properties}, ADR music_upload/09 §5) */
@ConfigurationProperties("music.deleted-file-sweep")
record DeletedMusicFileSweepProperties(Duration interval, int batchSize) {

    /** 원본 1, 이용허락서 5, 등록증 1. 교체(NSU-240)로 늘면 함께 고친다. */
    private static final int KEYS_PER_SONG = 7;

    /** S3 DeleteObjects 한 번에 지울 수 있는 키 수 */
    private static final int KEYS_PER_DELETE_CALL = 1000;

    /** 키 조회·표시 SQL과 스레드 지연 여유 */
    private static final Duration LEASE_SLACK = Duration.ofSeconds(30);

    DeletedMusicFileSweepProperties {
        // 실패한 곡을 1시간 안에 다시 맡는다. 1초보다 짧으면 빌리기 UPDATE가 쉬지 않고 나간다
        if (interval == null
                || interval.compareTo(Duration.ofSeconds(1)) < 0
                || interval.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalStateException("music.deleted-file-sweep.interval은 1초 이상 1시간 이하여야 한다: " + interval);
        }
        // 곡마다 키가 많아야 7개라 1,000곡이면 DeleteObjects 7번이다
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalStateException("music.deleted-file-sweep.batch-size는 1 이상 1000 이하여야 한다: " + batchSize);
        }
    }

    /** 한 묶음의 최장 처리 시간(인수 시간). 빌린 곡의 다음 시각을 적어도 이만큼 미룬다(ADR music_upload/09 §5). */
    Duration claimLease(Duration apiCallTimeout) {
        int deleteCalls = Math.ceilDiv(batchSize * KEYS_PER_SONG, KEYS_PER_DELETE_CALL);
        return apiCallTimeout.multipliedBy(deleteCalls).plus(LEASE_SLACK);
    }
}
