package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.exception.BusinessException;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.apache.tomcat.util.http.fileupload.impl.IOFileUploadException;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartException;

/** 실제 Tomcat에서 만들기 어려운 원인 사슬은 분류기에 직접 넣는다(ADR music_upload/04 §7.4, §13). */
class MultipartFailureTest {

    private static final long MAX_REQUEST_SIZE = 36L * 1024 * 1024;

    @Test
    void 서버_자원의_실패는_multipart가_아닌_예외로_감싼다() {
        List<Throwable> causes = List.of(
                new UncheckedIOException(new IOException("텍스트 파트를 다시 읽지 못함")),
                new IllegalStateException(new IOException("임시 디렉터리 없음")),
                new IOFileUploadException("파트 복사 실패", new IOException("디스크 가득 참")),
                new OutOfMemoryError());

        for (Throwable cause : causes) {
            MultipartException thrown = new MultipartException("파싱 실패", cause);

            assertThat(MultipartFormParts.failure(thrown, MAX_REQUEST_SIZE))
                    .as(cause.getClass().getSimpleName())
                    .isNotInstanceOfAny(MultipartException.class, BusinessException.class)
                    .hasCause(thrown);
        }
    }

    @Test
    void 파트_복사_중_난_실패라도_클라이언트_원인이면_입력_오류다() {
        MultipartException thrown =
                new MultipartException("파싱 실패", new IOFileUploadException("파트 복사 실패", new EOFException()));

        assertThat(MultipartFormParts.failure(thrown, MAX_REQUEST_SIZE)).isInstanceOf(BusinessException.class);
    }
}
