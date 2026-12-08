package com.nsu.capstone.board.application;

import org.jspecify.annotations.Nullable;

/**
 * 작성 요청에서 받은 원문. 검사와 정리는 서비스가 쓰기 자격을 확인한 뒤에 한다(14 §7.1). 분류도 문자열로 받아야 목록 밖의
 * 값이 쓰기 자격 {@code 403}보다 앞서 거절되지 않는다.
 */
public record PostSubmission(
        @Nullable String category,
        @Nullable String title,
        @Nullable String body) {}
