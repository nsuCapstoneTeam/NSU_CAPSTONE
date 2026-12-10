package com.nsu.capstone.global.web;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import jakarta.servlet.MultipartConfigElement;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Part;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.ClientAbortException;
import org.apache.tomcat.util.http.fileupload.FileUploadException;
import org.apache.tomcat.util.http.fileupload.InvalidFileNameException;
import org.apache.tomcat.util.http.fileupload.MultipartStream;
import org.apache.tomcat.util.http.fileupload.impl.FileCountLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.FileSizeLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.IOFileUploadException;
import org.apache.tomcat.util.http.fileupload.impl.SizeLimitExceededException;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/**
 * multipart 요청의 파트를 늦게 파싱해 읽는 유일한 곳(ADR music_upload/04 §7.3, profile_image/00 D14). 파싱은 {@link #read()}를
 * 부를 때 시작하고, {@link #close()}가 받은 임시 파일을 지운다.
 */
@Slf4j
@RequiredArgsConstructor
public class MultipartParts implements AutoCloseable {

    /** 본문이 중간에 끊기거나 늦어서 난 원인. MalformedStreamException은 본문이 중간에 끝났을 때 난다 */
    private static final List<Class<? extends Throwable>> CLIENT_CAUSES = List.of(
            ClientAbortException.class,
            EOFException.class,
            SocketTimeoutException.class,
            MultipartStream.MalformedStreamException.class);

    private final MultipartHttpServletRequest request;

    private final MultipartConfigElement limits;

    private boolean parsingStarted;

    public List<Part> read() {
        parsingStarted = true;
        // 파싱은 Spring 래퍼의 파싱 메서드로 시작한다. getParameter*는 Tomcat이 직접 파싱하고 쿼리 문자열이 섞인다
        try {
            request.getMultiFileMap();
        } catch (MultipartException e) {
            throw failure(e, limits.getMaxRequestSize());
        }
        try {
            return List.copyOf(request.getParts());
        } catch (IOException e) {
            throw new UncheckedIOException("파싱한 파트를 읽지 못했다", e);
        } catch (ServletException e) {
            throw new IllegalStateException("파싱한 파트를 읽지 못했다", e);
        }
    }

    @Override
    public void close() {
        for (Part part : receivedParts()) {
            try {
                part.delete();
            } catch (IOException e) {
                // 응답은 바꾸지 않는다. 남은 파일은 Spring의 정리가 한 번 더 지운다. 메시지에는 경로가 섞이므로 클래스 이름만 쓴다
                log.warn("multipart 임시 파일을 지우지 못했다: {}", e.getClass().getName());
            }
        }
    }

    /** Tomcat 파싱이 끝난 뒤 Spring 래퍼의 해석에서 실패할 수 있어, 읽기 성공 여부를 보지 않고 Tomcat에 다시 묻는다. */
    private Collection<Part> receivedParts() {
        // 읽은 적이 없으면 지우려고 본문을 파싱하지 않는다
        if (!parsingStarted) {
            return List.of();
        }
        try {
            return request.getParts();
        } catch (IOException | ServletException | RuntimeException e) {
            // Tomcat 파싱이 실패한 요청은 다시 파싱하지 않고 같은 실패를 던진다. 그때까지 만든 파일은 Tomcat이 이미 지웠다
            return List.of();
        }
    }

    /**
     * 파싱 실패를 원인 사슬의 타입으로 가른다(ADR music_upload/04 §7.4). 메시지는 보지 않는다. Spring은 Tomcat이 파트 수 초과에 단
     * 413까지 크기 초과로 감싸므로 Spring 예외 타입도 믿지 않는다.
     */
    static RuntimeException failure(RuntimeException thrown, long maxRequestSize) {
        if (cause(thrown, FileSizeLimitExceededException.class).isPresent()) {
            return new MaxUploadSizeExceededException(maxRequestSize);
        }
        // Tomcat은 파트 머리말 상한 초과에도 같은 타입을 던진다. 담긴 허용 크기로 가른다
        Optional<SizeLimitExceededException> size = cause(thrown, SizeLimitExceededException.class);
        if (size.isPresent()) {
            return size.get().getPermittedSize() == maxRequestSize
                    ? new MaxUploadSizeExceededException(maxRequestSize)
                    : invalid();
        }
        // InvalidFileNameException은 메시지에 파일 이름 원문을 담는다. 원인으로 남기지 않는다
        if (cause(thrown, FileCountLimitExceededException.class).isPresent()
                || cause(thrown, InvalidFileNameException.class).isPresent()) {
            return invalid();
        }
        // 클라이언트 쪽 원인은 감싼 타입과 상관없이 입력 오류다. 목록에 없는 원인은 서버 오류로 남아 ERROR 로그가 남는다
        if (CLIENT_CAUSES.stream().anyMatch(type -> cause(thrown, type).isPresent())) {
            return invalid();
        }
        // Tomcat은 파트를 임시 파일로 복사하다 난 모든 IOException을 IOFileUploadException으로 감싼다. 디스크 쓰기 실패도 든다
        if (cause(thrown, IOFileUploadException.class).isPresent()) {
            return serverFailure(thrown);
        }
        if (cause(thrown, FileUploadException.class).isPresent()) {
            return invalid();
        }
        // 서버 자원은 I/O로만 실패한다. I/O 원인이 없는 실행 예외는 파싱 중인 본문, 곧 입력이 만든 것이다
        if (cause(thrown, IOException.class).isEmpty()
                && cause(thrown, Error.class).isEmpty()) {
            // Tomcat·Spring의 버그가 400에 묻히지 않게 남긴다. 메시지에는 요청 값이 섞이므로 클래스 이름만 쓴다
            log.warn(
                    "multipart 본문을 해석하지 못해 입력 오류로 답한다: {}",
                    NestedExceptionUtils.getMostSpecificCause(thrown).getClass().getName());
            return invalid();
        }
        return serverFailure(thrown);
    }

    /** multipart 예외로 두지 않아 500과 메시지 없는 ERROR로 처리된다 */
    private static IllegalStateException serverFailure(RuntimeException thrown) {
        return new IllegalStateException("multipart 본문을 읽지 못했다", thrown);
    }

    private static <T extends Throwable> Optional<T> cause(Throwable thrown, Class<T> type) {
        return Stream.iterate(thrown, Objects::nonNull, Throwable::getCause)
                .filter(type::isInstance)
                .map(type::cast)
                .findFirst();
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
