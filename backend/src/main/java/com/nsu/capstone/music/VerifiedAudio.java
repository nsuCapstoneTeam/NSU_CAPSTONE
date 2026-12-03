package com.nsu.capstone.music;

import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 기록된 크기·SHA-256과 대조한 원본. AI client는 이 타입만 받는다(ADR music_upload/06 §3). */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class VerifiedAudio {

    private final byte[] content;

    private final Sha256 sha256;

    /** 크기와 SHA-256이 모두 같을 때만 값이 있다. */
    static Optional<VerifiedAudio> verify(byte[] content, long sizeBytes, Sha256 sha256) {
        boolean matches = content.length == sizeBytes && Sha256.of(content).equals(sha256);
        return matches ? Optional.of(new VerifiedAudio(content, sha256)) : Optional.empty();
    }
}
