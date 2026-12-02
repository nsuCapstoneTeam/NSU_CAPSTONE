package com.nsu.capstone.music;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

@RequiredArgsConstructor
class S3PrivateObjectStore implements PrivateObjectStore {

    private final S3Client s3;

    private final String bucket;

    @Override
    public boolean put(ObjectKey key, IncomingFile content, String contentType) {
        try (ReopenedContent body = new ReopenedContent(content)) {
            s3.putObject(
                    request -> request.bucket(bucket)
                            .key(key.getValue())
                            .contentType(contentType)
                            .ifNoneMatch("*"),
                    RequestBody.fromContentProvider(body, content.size(), contentType));
            return true;
        } catch (S3Exception e) {
            // 412: 같은 키의 객체가 이미 있다. 이 요청이 만든 객체가 아니다
            if (e.statusCode() == HttpStatus.PRECONDITION_FAILED.value()) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public void delete(ObjectKey key) {
        s3.deleteObject(request -> request.bucket(bucket).key(key.getValue()));
    }

    /** SDK가 재시도할 때마다 파일을 처음부터 다시 연다. 앞에 연 스트림은 닫는다. */
    @RequiredArgsConstructor
    private static final class ReopenedContent implements ContentStreamProvider, AutoCloseable {

        private final IncomingFile file;

        private InputStream current;

        @Override
        public InputStream newStream() {
            close();
            try {
                current = file.content().getInputStream();
                return current;
            } catch (IOException e) {
                throw new UncheckedIOException("업로드 파일을 열지 못했다", e);
            }
        }

        @Override
        public void close() {
            if (current == null) {
                return;
            }
            try {
                current.close();
            } catch (IOException e) {
                throw new UncheckedIOException("업로드 파일을 닫지 못했다", e);
            }
        }
    }
}
