package com.nsu.capstone.board.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * 목록의 위치. 마지막으로 준 글의 저장한 작성 시각(마이크로초)과 id만 담는다. 클라이언트가 해석하지 않는 불투명 값이라
 * {@code v1:<마이크로초>:<id>}를 base64url(패딩 없음)로 감싼다(00 §5.1, 14 게시판 API §13.1).
 */
// shortcut: comment.application.CommentCursor와 같은 규칙의 사본이다(ADR board_posts/01 결정 10), 세 번째 목록이 생기면 공용으로 올린다
record PostCursor(Instant createdAt, UUID id) {

    private static final String VERSION = "v1";
    private static final long MICROS_PER_SECOND = 1_000_000L;
    // 서버가 만들 수 있는 작성 시각의 범위(1970-01-01 ~ 9999-12-31T23:59:59.999999Z). 밖의 값은 우리가 준 적 없는 cursor다
    private static final long MIN_MICROS = 0L;
    private static final long MAX_MICROS = 253_402_300_799_999_999L;

    static PostCursor of(BoardPost post) {
        return new PostCursor(post.createdAt(), post.id());
    }

    /** 우리가 만든 값과 글자 하나까지 같을 때만 받는다. 아니면 400 VALIDATION_ERROR다. */
    static @Nullable PostCursor parse(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8).split(":", -1);
            if (parts.length != 3 || !parts[0].equals(VERSION)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            long micros = Long.parseLong(parts[1]);
            if (micros < MIN_MICROS || micros > MAX_MICROS) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            PostCursor cursor = new PostCursor(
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
        long micros = createdAt.getEpochSecond() * MICROS_PER_SECOND + createdAt.getNano() / 1000;
        String text = VERSION + ":" + micros + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
