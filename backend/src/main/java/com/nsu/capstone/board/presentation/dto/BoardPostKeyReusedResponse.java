package com.nsu.capstone.board.presentation.dto;

import com.nsu.capstone.board.application.BoardPostKeyReusedException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.UUID;

/**
 * 같은 키로 다른 내용을 보낸 요청의 422 본문. {@code code}·{@code message}에 먼저 저장한 글의 {@code postId}를 더한다
 * (14 게시판 API §7.2). 다른 오류 응답은 {@code {code, message}} 그대로다.
 */
public record BoardPostKeyReusedResponse(String code, String message, UUID postId) {

    public static BoardPostKeyReusedResponse from(BoardPostKeyReusedException exception) {
        ErrorCode errorCode = exception.getErrorCode();
        return new BoardPostKeyReusedResponse(errorCode.getCode(), errorCode.getMessage(), exception.getPostId());
    }
}
