package com.nsu.capstone.board.application;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * 목록의 위치. 마지막으로 준 글의 저장한 작성 시각(마이크로초)과 id만 담는다. 클라이언트가 해석하지 않는 불투명 값이라
 * {@code v1:<마이크로초>:<id>}를 base64url(패딩 없음)로 감싼다(00 §5.1, 14 게시판 API §13.1).
 */
// shortcut: comment.application.CommentCursor와 같은 규칙의 사본이다(ADR board_posts/01 결정 10), 세 번째 목록이 생기면 공용으로 올린다
record PostCursor(Instant createdAt, UUID id) {

    private static final String VERSION = "v1";
    private static final long MICROS_PER_SECOND = 1_000_000L;

    static PostCursor of(BoardPost post) {
        return new PostCursor(post.createdAt(), post.id());
    }

    String encode() {
        long micros = createdAt.getEpochSecond() * MICROS_PER_SECOND + createdAt.getNano() / 1000;
        String text = VERSION + ":" + micros + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
