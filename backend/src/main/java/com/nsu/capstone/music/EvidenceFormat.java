package com.nsu.capstone.music;

import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 이용허락서와 등록증으로 받는 서류 형식 */
@Getter
@RequiredArgsConstructor
enum EvidenceFormat {
    PDF("application/pdf"),
    JPEG("image/jpeg"),
    PNG("image/png");

    private final String contentType;

    /** 받는 서류 형식이 아니면 비어 있다. 서류의 내용은 읽지 않는다. */
    static Optional<EvidenceFormat> detect(IncomingFile file) throws IOException {
        String mediaType = FileSignature.mediaType(file);
        return Arrays.stream(values())
                .filter(format -> format.contentType.equals(mediaType))
                .findFirst();
    }
}
