package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import java.util.UUID;

/** 업로드 판정의 결과. 새 곡은 파일 내용 검사를 통과해야만 만든다. */
sealed interface UploadDecision {

    record ReturnExisting(UUID musicId) implements UploadDecision {}

    record Reject(ErrorCode error) implements UploadDecision {}

    record Create(ContentVerdict.Accepted content) implements UploadDecision {}
}
