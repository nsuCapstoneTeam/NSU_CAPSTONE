package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import java.util.List;

/** 파일 내용 검사(04 §2.2 검사 7~9)의 결과. 잠금 밖에서 미리 재고 순서에 맞춰 잠금 안에서 보고한다. */
sealed interface ContentVerdict {

    record Accepted(AudioFacts audio, List<License> licenses) implements ContentVerdict {}

    record Rejected(ErrorCode error) implements ContentVerdict {}

    /** 검사를 통과해 저장할 이용허락서 */
    record License(IncomingFile file, Sha256 sha256, EvidenceFormat format) {}
}
