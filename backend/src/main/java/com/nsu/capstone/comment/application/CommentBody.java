package com.nsu.capstone.comment.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.text.UserText;
import org.jspecify.annotations.Nullable;

/** 검사를 마친 댓글 본문. 컨트롤러는 본문을 문자열 그대로 넘기고, 이 클래스가 규칙을 한 곳에서 검사한다. */
record CommentBody(String value) {

    private static final int MAX_LENGTH = 1000;

    /** 줄바꿈을 LF로 맞추고 LF·TAB 밖의 제어 문자를 거절한 뒤 공용 규칙({@link UserText})을 적용한다(10 행사 댓글 API §3). */
    static CommentBody parse(@Nullable String raw) {
        if (raw == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        String lines = raw.replace("\r\n", "\n").replace('\r', '\n');
        // 앞뒤 공백을 지우기 전에 본다. 세로 탭·폼 피드는 공백이기도 해서 뒤에 보면 조용히 지워진다
        if (lines.codePoints().anyMatch(cp -> cp != '\n' && cp != '\t' && Character.isISOControl(cp))) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return new CommentBody(UserText.required(lines, MAX_LENGTH));
    }
}
