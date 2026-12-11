package com.nsu.capstone.music;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Slf4j
@RequiredArgsConstructor
class S3PrivateObjectStore implements PrivateObjectStore {

    /** S3 DeleteObjects가 한 요청에 받는 키 수의 상한 */
    private static final int MAX_KEYS_PER_DELETE = 1000;

    private final S3Client s3;

    private final String bucket;

    private final Duration sourceReadTimeout;

    @Override
    public boolean put(ObjectKey key, IncomingFile content, String contentType) {
        try (ReopenedContent body = new ReopenedContent(content)) {
            s3.putObject(
                    request -> request.bucket(bucket)
                            .key(key.getValue())
                            .contentType(contentType)
                            // 원본 주소로 받는 응답(200·206)이 브라우저·중간 캐시에 남지 않게 한다(ADR recommendation_generation/03 D11)
                            .cacheControl("no-store")
                            .ifNoneMatch("*"),
                    RequestBody.fromContentProvider(body, content.size(), contentType));
            return true;
        } catch (S3Exception e) {
            // 412: 같은 키의 객체가 이미 있다. 덮어쓰지 않았다
            if (e.statusCode() == HttpStatus.PRECONDITION_FAILED.value()) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public SourceRead read(ObjectKey key, long expectedSize) {
        int limit = Math.toIntExact(expectedSize);
        try {
            // 본문을 transformer 안에서 읽어야 요청 상한이 본문까지 걸린다. client의 시도별 상한은 저장용이라 함께 바꾼다
            return s3.getObject(
                    request -> request.bucket(bucket)
                            .key(key.getValue())
                            .overrideConfiguration(limits ->
                                    limits.apiCallTimeout(sourceReadTimeout).apiCallAttemptTimeout(sourceReadTimeout)),
                    (response, body) -> {
                        byte[] content = body.readNBytes(limit + 1);
                        if (content.length <= limit) {
                            return new SourceRead.Bytes(content);
                        }
                        // 닫기만 하면 HTTP client가 남은 본문을 끝까지 받는다
                        body.abort();
                        return new SourceRead.Oversized();
                    });
        } catch (ApiCallTimeoutException | ApiCallAttemptTimeoutException e) {
            return new SourceRead.TimedOut();
        } catch (NoSuchKeyException e) {
            return new SourceRead.Unavailable("NoSuchKey");
        } catch (S3Exception e) {
            // s3:ListBucket 권한이 없으면 없는 키도 403으로 온다
            if (e.statusCode() == HttpStatus.FORBIDDEN.value()) {
                return new SourceRead.Unavailable("AccessDenied");
            }
            return new SourceRead.Failed("HTTP_" + e.statusCode());
        } catch (SdkException e) {
            return new SourceRead.Failed(e.getClass().getSimpleName());
        }
    }

    @Override
    public Set<ObjectKey> delete(List<ObjectKey> keys) {
        Set<ObjectKey> confirmed = new HashSet<>();
        // 객체 목록이 빈 DeleteObjects는 S3가 거절한다. 키가 없으면 묶음도 없다
        for (int from = 0; from < keys.size(); from += MAX_KEYS_PER_DELETE) {
            List<ObjectKey> batch = keys.subList(from, Math.min(from + MAX_KEYS_PER_DELETE, keys.size()));
            try {
                confirmed.addAll(deleteBatch(batch));
            } catch (SdkException e) {
                // 실패한 묶음의 키는 여기서만 안다. 커밋 뒤 삭제라, 남는 객체를 줄이도록 나머지 묶음도 보낸다
                // 키마다 예외를 붙이면 같은 스택이 묶음 크기만큼 남는다
                log.warn("S3 객체 삭제 요청이 실패했다. 키 {}개", batch.size(), e);
                batch.forEach(key -> log.warn("객체를 지우지 못해 정리 작업에 맡긴다: {}", key.getValue()));
            }
        }
        return confirmed;
    }

    /** 저장소가 지우지 못했다고 답한 키를 뺀 나머지를 돌려준다. */
    private List<ObjectKey> deleteBatch(List<ObjectKey> keys) {
        List<ObjectIdentifier> objects = keys.stream()
                .map(key -> ObjectIdentifier.builder().key(key.getValue()).build())
                .toList();
        // 키별 실패는 예외가 아니라 응답에 담겨 온다
        Set<String> refused = new HashSet<>();
        s3.deleteObjects(request -> request.bucket(bucket)
                        .delete(delete -> delete.objects(objects).quiet(true)))
                .errors()
                .forEach(error -> {
                    log.warn("객체를 지우지 못해 정리 작업에 맡긴다: {} ({})", error.key(), error.code());
                    refused.add(error.key());
                });
        return keys.stream().filter(key -> !refused.contains(key.getValue())).toList();
    }

    @Override
    public void requirePermanentDeletes() {
        // 버전 관리를 켠 적이 있는 버킷(Enabled·Suspended)의 삭제는 표식만 더해, 실명 서류가 이전 버전으로 남는다
        String status;
        try {
            status = s3.getBucketVersioning(request -> request.bucket(bucket)).statusAsString();
        } catch (SdkException e) {
            // 확인하지 못한 버킷에는 쓰지 않는다
            throw new IllegalStateException("S3 버킷 " + bucket + "의 버전 관리 상태를 확인하지 못했다", e);
        }
        if (status != null) {
            throw new IllegalStateException("S3 버킷 " + bucket + "은 버전 관리를 한 번도 켜지 않은 상태여야 한다. 지금 버전 관리 상태: " + status);
        }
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
