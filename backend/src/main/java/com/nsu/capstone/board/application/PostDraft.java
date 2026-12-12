package com.nsu.capstone.board.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.text.UserText;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

/** 검사와 정리를 마친 게시글 내용. */
record PostDraft(BoardCategory category, String title, String body) {

    private static final int TITLE_MAX = 100;
    private static final int BODY_MAX = 3000;

    static PostDraft parse(PostSubmission submission) {
        return new PostDraft(
                category(submission.category()),
                title(submission.title()),
                UserText.requiredMultiline(submission.body(), BODY_MAX));
    }

    /**
     * 제목은 한 줄이다. 정리하기 전에 제어 문자와 줄·문단 구분자(U+2028, U+2029)를 거절한다. 탭·줄바꿈은 공백이기도 해서
     * 정리 뒤에 보면 앞뒤에 있던 것이 조용히 지워진다(14 §3).
     */
    private static String title(@Nullable String raw) {
        if (raw != null
                && raw.codePoints().anyMatch(cp -> Character.isISOControl(cp) || cp == 0x2028 || cp == 0x2029)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return UserText.required(raw, TITLE_MAX);
    }

    /** 목록 밖의 값, 대소문자가 다른 값, 앞뒤 공백이 붙은 값은 거절한다. 작성과 목록이 같은 규칙을 쓴다. */
    static BoardCategory category(@Nullable String raw) {
        return Arrays.stream(BoardCategory.values())
                .filter(category -> category.name().equals(raw))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR));
    }

    /**
     * 같은 키로 다시 보낸 요청을 가리는 SHA-256 hex다. 입력은 {@code "v1"}, 분류, 제목, 본문을 NUL로 이은 문자열이다. NUL은
     * {@link UserText}가 거절하므로 필드 경계가 모호하지 않다. {@code v1}은 입력 규칙이 바뀔 때 이전 해시와 구별하려는 표시다.
     */
    String requestHash() {
        String joined = String.join("\0", "v1", category.name(), title, body);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(joined.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없다", e);
        }
    }
}
