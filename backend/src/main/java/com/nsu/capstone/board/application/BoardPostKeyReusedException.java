package com.nsu.capstone.board.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.UUID;
import lombok.Getter;

/**
 * 같은 키로 다른 내용을 보냈다(422 {@code IDEMPOTENCY_KEY_REUSED}). 응답에 먼저 저장한 글의 id를 실어, 클라이언트가
 * 그 글을 알아볼 수 있게 한다(14 게시판 API §5).
 */
@Getter
public final class BoardPostKeyReusedException extends BusinessException {

    private final UUID postId;

    public BoardPostKeyReusedException(UUID postId) {
        super(ErrorCode.IDEMPOTENCY_KEY_REUSED, null, "같은 멱등 키로 다른 내용의 게시글 작성을 보냈다: postId=" + postId);
        this.postId = postId;
    }
}
