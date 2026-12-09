package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * 행사 찾기의 위치. 마지막으로 준 행사의 시작 시각(마이크로초)과 id만 담는다. `e1:<마이크로초>:<id>`를
 * base64url(패딩 없음)로 감싼다. 댓글 cursor와 같은 방식이고 접두어가 달라 서로의 cursor를 받지 않는다
 * (ADR event_management/07 결정 4).
 */
public record EventCursor(Instant startAt, UUID id) {

    private static final String VERSION = "e1";
    private static final long MICROS_PER_SECOND = 1_000_000L;
    // 행사 시작 시각이 될 수 있는 범위(1970-01-01 ~ 9999-12-31T23:59:59.999999Z). 밖의 값은 우리가 준 적 없는 cursor다
    private static final long MIN_MICROS = 0L;
    private static final long MAX_MICROS = 253_402_300_799_999_999L;

    static EventCursor of(Event event) {
        return new EventCursor(event.getStartAt(), event.getId());
    }

    /** 우리가 만든 값과 글자 하나까지 같을 때만 받는다. 아니면 400 VALIDATION_ERROR다. */
    public static EventCursor parse(String raw) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8).split(":", -1);
            if (parts.length != 3 || !parts[0].equals(VERSION)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            long micros = Long.parseLong(parts[1]);
            if (micros < MIN_MICROS || micros > MAX_MICROS) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            EventCursor cursor = new EventCursor(
                    Instant.ofEpochSecond(
                            Math.floorDiv(micros, MICROS_PER_SECOND), Math.floorMod(micros, MICROS_PER_SECOND) * 1000),
                    UUID.fromString(parts[2]));
            if (!cursor.encode().equals(raw)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            return cursor;
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    String encode() {
        long micros = startAt.getEpochSecond() * MICROS_PER_SECOND + startAt.getNano() / 1000;
        String text = VERSION + ":" + micros + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
