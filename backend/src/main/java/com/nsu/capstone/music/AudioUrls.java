package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * 원본 음원의 재생 주소(API 02 §2.5, ADR recommendation_generation/03 D3). 재생 권한은 부르는 쪽이 먼저 판정한다.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AudioUrls {

    private final MusicProperties.Playback playback;

    /** 빈이 아니다. 재생 스위치가 꺼져 있으면 null이다. */
    private final S3Presigner presigner;

    private final String bucket;

    private final MusicTable table;

    private final Clock clock;

    /** 빈이 닫힐 때 서명기를 닫는다. */
    void close() {
        if (presigner != null) {
            presigner.close();
        }
    }

    /** 서버의 재생 스위치(music.playback.enabled)가 켜져 있는지 */
    public boolean isEnabled() {
        return playback.enabled();
    }

    /**
     * 그 revision 원본의 읽기 주소를 서명한다. 트랜잭션 밖에서 부른다. 서명은 로컬 계산이라 네트워크를 쓰지 않는다.
     * 만료는 발급 시각(초 아래를 버림)에 설정한 유효 시간을 더한 시각이다.
     */
    public SignedAudioUrl sign(UUID musicId, long audioRevision) {
        if (!playback.enabled()) {
            throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
        }
        ObjectKey key = table.findAudioKey(musicId, audioRevision)
                .orElseThrow(() -> new BusinessException(ErrorCode.MUSIC_NOT_FOUND));
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Duration ttl = playback.urlTtl();
        try {
            String url = presigner
                    .presignGetObject(request -> request.signatureDuration(ttl)
                            .getObjectRequest(get -> get.bucket(bucket)
                                    .key(key.getValue())
                                    // 200 응답의 보조 장치다. 206은 객체 메타데이터가 맡는다(ADR recommendation_generation/03 D11)
                                    .responseCacheControl("no-store")))
                    .url()
                    .toString();
            return new SignedAudioUrl(url, issuedAt, issuedAt.plus(ttl));
        } catch (SdkException e) {
            // 서명 실패 메시지에는 주소가 없다. 주소는 서명이 끝나야 생기기 때문이다
            log.error("재생 주소 서명에 실패했다: musicId={}, audioRevision={}", musicId, audioRevision, e);
            throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
        }
    }
}
