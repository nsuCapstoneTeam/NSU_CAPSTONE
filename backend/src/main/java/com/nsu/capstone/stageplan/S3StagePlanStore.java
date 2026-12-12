package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.image.NormalizedImage;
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
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.identity.spi.AwsSessionCredentialsIdentity;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

// shortcut: 프로필 이미지 저장·서명·정리 코드를 복사했다, 세 번째 파일 기능을 만들 때 global로 합친다
@Slf4j
@RequiredArgsConstructor
class S3StagePlanStore implements StagePlanStore, AutoCloseable {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final AwsCredentialsProvider credentials;
    private final String bucket;

    @Override
    public void put(String objectKey, NormalizedImage image) {
        StagePlanStore.requireNoTransaction();
        s3.putObject(
                request -> request.bucket(bucket)
                        .key(objectKey)
                        .contentType("image/jpeg")
                        .cacheControl("private, no-cache"),
                RequestBody.fromContentProvider(image::openStream, image.byteSize(), "image/jpeg"));
    }

    /** music 모듈의 같은 검사를 여기에도 둔다(music 저장소를 공개하지 않는다, ADR profile_image/00 D8). */
    @Override
    public void requirePermanentDeletes() {
        // 버전 관리를 켠 적이 있는 버킷(Enabled·Suspended)의 삭제는 표식만 더해 지운 도면이 이전 버전으로 남는다
        String status;
        try {
            status = s3.getBucketVersioning(request -> request.bucket(bucket)).statusAsString();
        } catch (SdkException e) {
            throw new IllegalStateException("S3 버킷 " + bucket + "의 버전 관리 상태를 확인하지 못했다", e);
        }
        if (status != null) {
            throw new IllegalStateException("S3 버킷 " + bucket + "은 버전 관리를 한 번도 켜지 않은 상태여야 한다. 지금 버전 관리 상태: " + status);
        }
    }

    @Override
    public Optional<SignedUrl> presign(String objectKey, Duration ttl) {
        StagePlanStore.requireNoTransaction();
        // 서명에 쓴 자격 증명의 만료를 알아야 하므로 먼저 꺼내 그것으로 서명한다
        AwsCredentials used = credentials.resolveCredentials();
        // 브라우저 캐시가 주소 만료 뒤에 재검증 없이 쓰지 않게 응답 머리글을 함께 서명한다(ADR profile_image/00 D12)
        Instant expiresAt = Instant.now().plus(ttl);
        PresignedGetObjectRequest signed = presigner.presignGetObject(presign -> presign.signatureDuration(ttl)
                .getObjectRequest(get -> get.bucket(bucket)
                        .key(objectKey)
                        .responseCacheControl("private, must-revalidate")
                        .responseExpires(expiresAt)
                        .overrideConfiguration(
                                request -> request.credentialsProvider(StaticCredentialsProvider.create(used)))));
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
        StagePlanStore.requireNoTransaction();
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
                    log.warn("무대 도면 객체를 지우지 못했다: {} ({})", error.key(), error.code());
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
