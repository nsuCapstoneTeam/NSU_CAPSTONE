package com.nsu.capstone.profileimage;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.identity.spi.AwsSessionCredentialsIdentity;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

@Slf4j
@RequiredArgsConstructor
class S3ProfileImageStore implements ProfileImageStore, AutoCloseable {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final AwsCredentialsProvider credentials;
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
    public Optional<SignedUrl> presign(String objectKey, Duration ttl) {
        // 서명에 쓴 자격 증명의 만료를 알아야 하므로 먼저 꺼내 그것으로 서명한다
        AwsCredentials used = credentials.resolveCredentials();
        // 브라우저 캐시가 주소 만료 뒤에 재검증 없이 쓰지 않게 응답 머리글을 함께 서명한다(ADR D12)
        Instant expiresAt = Instant.now().plus(ttl);
        PresignedGetObjectRequest signed = presigner.presignGetObject(presign -> presign.signatureDuration(ttl)
                .getObjectRequest(get -> get.bucket(bucket)
                        .key(objectKey)
                        .responseCacheControl("private, must-revalidate")
                        .responseExpires(expiresAt)
                        .overrideConfiguration(request ->
                                request.credentialsProvider(StaticCredentialsProvider.create(used)))));
        return Optional.of(new SignedUrl(signed.url().toString(), reusableUntil(signed.expiration(), used)));
    }

    /** 자격 증명이 먼저 만료되면 S3는 주소 만료 전에도 거절한다. 만료를 모르는 임시 자격 증명의 주소는 다시 쓰지 않는다. */
    private static Instant reusableUntil(Instant urlExpiry, AwsCredentials used) {
        Optional<Instant> credentialExpiry = used.expirationTime();
        if (credentialExpiry.isEmpty()) {
            return used instanceof AwsSessionCredentialsIdentity ? Instant.EPOCH : urlExpiry;
        }
        return credentialExpiry.get().isBefore(urlExpiry) ? credentialExpiry.get() : urlExpiry;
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
        presigner.close();
        s3.close();
    }
}
