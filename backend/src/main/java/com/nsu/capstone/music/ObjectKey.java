package com.nsu.capstone.music;

import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 비공개 버킷의 객체 키. 서버가 만든 UUID로만 만들고 아티스트의 파일 이름은 쓰지 않는다(04 §2.4). */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class ObjectKey {

    private final String value;

    static ObjectKey aiSample(UUID id) {
        return new ObjectKey("private/ai-samples/" + id);
    }

    static ObjectKey rightsEvidence(UUID id) {
        return new ObjectKey("private/rights-evidence/" + id);
    }

    /** 이 서버가 만들어 DB에 남긴 키 */
    static ObjectKey stored(String value) {
        return new ObjectKey(value);
    }
}
