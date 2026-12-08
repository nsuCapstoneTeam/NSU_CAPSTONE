package com.nsu.capstone.profileimage;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;

@Slf4j
@RequiredArgsConstructor
class S3ProfileImageStore implements ProfileImageStore, AutoCloseable {

    private final S3Client s3;
    private final String bucket;

    @Override
    public void put(String objectKey, byte[] jpeg) {
        s3.putObject(
                request -> request.bucket(bucket)
                        .key(objectKey)
                        .contentType("image/jpeg")
                        .cacheControl("private, no-cache"),
                RequestBody.fromBytes(jpeg));
    }

    @Override
    public Set<String> deleteAll(Collection<String> objectKeys) {
        // 객체 목록이 빈 DeleteObjects는 S3가 거절한다
        if (objectKeys.isEmpty()) {
            return Set.of();
        }
        List<ObjectIdentifier> objects = objectKeys.stream()
                .map(key -> ObjectIdentifier.builder().key(key).build())
                .toList();
        Set<String> deleted = new HashSet<>(objectKeys);
        // 키별 실패는 예외가 아니라 응답에 담겨 온다
        s3.deleteObjects(request -> request.bucket(bucket)
                        .delete(delete -> delete.objects(objects).quiet(true)))
                .errors()
                .forEach(error -> {
                    log.warn("프로필 이미지 객체를 지우지 못했다: {} ({})", error.key(), error.code());
                    deleted.remove(error.key());
                });
        return deleted;
    }

    @Override
    public void close() {
        s3.close();
    }
}
