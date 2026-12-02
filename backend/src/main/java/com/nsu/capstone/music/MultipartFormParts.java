package com.nsu.capstone.music;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/** multipart 요청의 파트를 읽는다(ADR music_upload/04 §7.3). 파일 이름과 파트의 Content-Type은 넘기지 않는다. */
record MultipartFormParts(MultipartHttpServletRequest request) implements FormParts {

    @Override
    public List<FormPart> read() {
        // 파싱은 Spring 래퍼의 파싱 메서드로 시작한다. getParameter*는 Tomcat이 직접 파싱하고 쿼리 문자열이 섞인다
        request.getMultiFileMap();
        try {
            List<FormPart> parts = new ArrayList<>();
            for (Part part : request.getParts()) {
                parts.add(formPart(part));
            }
            return List.copyOf(parts);
        } catch (IOException e) {
            throw new UncheckedIOException("파싱한 파트를 읽지 못했다", e);
        } catch (ServletException e) {
            throw new IllegalStateException("파싱한 파트를 읽지 못했다", e);
        }
    }

    private static FormPart formPart(Part part) throws IOException {
        if (part.getSubmittedFileName() != null) {
            return new FormPart.Attachment(part.getName(), new IncomingFile(part.getSize(), part::getInputStream));
        }
        try (InputStream in = part.getInputStream()) {
            return new FormPart.Text(part.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
