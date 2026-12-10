package com.nsu.capstone.music;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MimeTypes;

/** 파일 앞부분의 바이트만 보고 형식을 판별한다. 이름 힌트를 주지 않는다. */
final class FileSignature {

    private FileSignature() {}

    static String mediaType(IncomingFile file) throws IOException {
        try (InputStream content = new BufferedInputStream(file.content().getInputStream())) {
            return MimeTypes.getDefaultMimeTypes()
                    .detect(content, new Metadata())
                    .toString();
        }
    }
}
