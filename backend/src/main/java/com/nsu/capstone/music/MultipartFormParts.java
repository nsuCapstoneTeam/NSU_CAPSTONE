package com.nsu.capstone.music;

import com.nsu.capstone.global.web.MultipartParts;
import jakarta.servlet.MultipartConfigElement;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/** multipart 파트를 곡 API의 칸 모양으로 바꾼다(ADR music_upload/04 §7.3). 파일 이름과 파트의 Content-Type은 넘기지 않는다. */
class MultipartFormParts implements FormParts {

    /** 텍스트 칸 하나의 상한. 가장 긴 칸(곡명 100자)보다 넉넉하다 */
    private static final int MAX_TEXT_BYTES = 4 * 1024;

    private final MultipartParts parts;

    MultipartFormParts(MultipartHttpServletRequest request, MultipartConfigElement limits) {
        this.parts = new MultipartParts(request, limits);
    }

    @Override
    public List<FormPart> read() {
        List<Part> received = parts.read();
        try {
            List<FormPart> fields = new ArrayList<>();
            for (Part part : received) {
                fields.add(formPart(part));
            }
            return List.copyOf(fields);
        } catch (IOException e) {
            throw new UncheckedIOException("파싱한 파트를 읽지 못했다", e);
        }
    }

    @Override
    public void close() {
        parts.close();
    }

    private static FormPart formPart(Part part) throws IOException {
        if (part.getSubmittedFileName() != null) {
            return new FormPart.Attachment(part.getName(), new IncomingFile(part.getSize(), part::getInputStream));
        }
        try (InputStream in = part.getInputStream()) {
            byte[] value = in.readNBytes(MAX_TEXT_BYTES + 1);
            if (value.length > MAX_TEXT_BYTES) {
                throw FormFields.invalid();
            }
            return new FormPart.Text(part.getName(), utf8(value));
        }
    }

    /** 새로 만든 decoder는 틀린 바이트를 대체 문자로 바꾸지 않고 실패한다. 바뀐 값을 저장하지 않으려는 것이다. */
    private static String utf8(byte[] value) {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(value))
                    .toString();
        } catch (CharacterCodingException e) {
            throw FormFields.invalid();
        }
    }
}
