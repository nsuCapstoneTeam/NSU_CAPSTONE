package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.music.AudioUrls;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 즉시 추천의 재생 표(API 02 §8.3·§8.6, ADR recommendation_generation/04 D2~D4). 서버에 저장하지 않는다. */
@Slf4j
@Component
class PlaybackTokens {

    static final Duration VALIDITY = Duration.ofHours(24);

    private static final byte VERSION = 1;
    private static final byte[] PURPOSE = "nsu-instant-playback-v1".getBytes(StandardCharsets.US_ASCII);
    private static final String HMAC = "HmacSHA256";
    private static final int MAC_BYTES = 32;
    private static final int MINIMUM_KEY_BYTES = 32;
    private static final Pattern BASE64URL = Pattern.compile("[A-Za-z0-9_-]+");
    /** 버전 1 + 음원 버전 8 + 만료 8 + HMAC 32 = 49바이트를 채움 없이 base64url로 쓴 길이 */
    private static final int TOKEN_CHARS = 66;

    /** 재생 스위치가 꺼져 있으면 null이다. */
    private final SecretKeySpec key;

    private final Clock clock;

    /** 스위치가 켜져 있으면 키를 읽고 검사한다. 없거나 Base64가 아니거나 32바이트 미만이면 시작하지 않는다. 메시지에 값을 넣지 않는다. */
    PlaybackTokens(InstantSearchProperties properties, AudioUrls audioUrls, Clock clock) {
        this.key = audioUrls.isEnabled() ? requireKey(properties.playbackTokenSecret()) : null;
        this.clock = clock;
    }

    private static SecretKeySpec requireKey(String secret) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException notBase64) {
            // 예외 메시지에 값의 문자가 들어갈 수 있어 원인으로 잇지 않는다
            throw invalidKey();
        }
        if (bytes.length < MINIMUM_KEY_BYTES) {
            throw invalidKey();
        }
        return new SecretKeySpec(bytes, HMAC);
    }

    private static IllegalStateException invalidKey() {
        return new IllegalStateException(
                "재생 스위치가 켜져 있으면 recommendation.instant.playback-token-secret(환경 변수 MUSIC_PLAYBACK_TOKEN_SECRET)에 "
                        + "Base64로 디코드해 32바이트 이상인 값이 필요하다");
    }

    /** 머리글 모양만 본다. 없음·빈 값·base64url 밖 문자면 400 VALIDATION_ERROR. */
    static void requireWellFormed(String header) {
        if (header == null || !BASE64URL.matcher(header).matches()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    /** 응답 하나의 만료 시각: 지금(초 아래 버림) + 24시간. */
    Instant expiryFromNow() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS).plus(VALIDITY);
    }

    /** 표 하나. Mac은 스레드에 안전하지 않아 필드로 두지 않는다. */
    String issue(UUID userId, MusicRevision shown, Instant expiresAt) {
        long audioRevision = shown.audioRevision();
        long expiry = expiresAt.getEpochSecond();
        byte[] mac = sign(userId, shown.musicId(), audioRevision, expiry);
        ByteBuffer token = ByteBuffer.allocate(1 + 8 + 8 + MAC_BYTES);
        token.put(VERSION).putLong(audioRevision).putLong(expiry).put(mac);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token.array());
    }

    /**
     * 이 회원·이 곡의 살아 있는 표면 표의 음원 버전을, 아니면 409 INSTANT_RECOMMENDATION_EXPIRED를 던진다. 서명을 확인하기 전의 값은
     * 쓰지 않는다.
     */
    MusicRevision verify(String token, UUID userId, UUID musicId) {
        if (token.length() != TOKEN_CHARS) {
            throw malformed(userId, musicId, "FORMAT");
        }
        byte[] decoded;
        try {
            decoded = Base64.getUrlDecoder().decode(token);
        } catch (IllegalArgumentException notBase64) {
            throw malformed(userId, musicId, "FORMAT");
        }
        // JDK 디코더는 마지막 문자의 남는 비트를 보지 않는다. 같은 바이트를 다른 문자열로 쓴 표를 거절한다
        if (!Base64.getUrlEncoder().withoutPadding().encodeToString(decoded).equals(token)) {
            throw malformed(userId, musicId, "FORMAT");
        }
        ByteBuffer bytes = ByteBuffer.wrap(decoded);
        if (bytes.get() != VERSION) {
            throw malformed(userId, musicId, "FORMAT");
        }
        long audioRevision = bytes.getLong();
        long expiry = bytes.getLong();
        byte[] mac = new byte[MAC_BYTES];
        bytes.get(mac);
        if (!MessageDigest.isEqual(mac, sign(userId, musicId, audioRevision, expiry))) {
            throw malformed(userId, musicId, "SIGNATURE");
        }
        if (!clock.instant().isBefore(Instant.ofEpochSecond(expiry))) {
            throw expired();
        }
        return new MusicRevision(musicId, audioRevision);
    }

    /** 위조 시도와 키 교체를 알아보려고 회원, 곡, 이유만 남긴다. 표는 남기지 않는다. */
    private static BusinessException malformed(UUID userId, UUID musicId, String reason) {
        log.warn("재생 표 검사에 실패했다: 회원 {}, 곡 {}, 이유 {}", userId, musicId, reason);
        return expired();
    }

    private static BusinessException expired() {
        return new BusinessException(ErrorCode.INSTANT_RECOMMENDATION_EXPIRED);
    }

    private byte[] sign(UUID userId, UUID musicId, long audioRevision, long expiry) {
        ByteBuffer input = ByteBuffer.allocate(PURPOSE.length + 1 + 16 + 16 + 8 + 8);
        input.put(PURPOSE).put(VERSION);
        putUuid(input, userId);
        putUuid(input, musicId);
        input.putLong(audioRevision).putLong(expiry);
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return mac.doFinal(input.array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("재생 표 서명에 실패했다", e);
        }
    }

    private static void putUuid(ByteBuffer buffer, UUID id) {
        buffer.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }
}
