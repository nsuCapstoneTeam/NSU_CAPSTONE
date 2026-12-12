package com.nsu.capstone.profileimage;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.image.DecodeSlots;
import com.nsu.capstone.global.image.ImageNormalizer;
import com.nsu.capstone.global.image.NormalizedImage;
import com.nsu.capstone.global.web.MultipartParts;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkException;

/** 이미지를 바꾸고 지우는 순서를 정한다. 트랜잭션 안에서는 저장소를 부르지 않는다(ADR profile_image/00 D7). */
@Slf4j
@Component
class ProfileImageWriter {

    /** PostgreSQL SQL state: lock_timeout 초과(55P03), 교착(40P01) */
    private static final Set<String> LOCK_FAILURES = Set.of("55P03", "40P01");

    private final ProfileImageTable table;
    private final TransactionTemplate transaction;
    private final ProfileImageStore store;
    private final ProfileImageProperties properties;
    private final ImageNormalizer normalizer;
    private final DecodeSlots decodeSlots;
    private final ProfileImageSigner signer;
    private final AccountWriteAccess accounts;

    /** 정규화기 빈이 기본 후보가 아니라서 이름을 지정해야 한다. Lombok은 매개변수의 @Qualifier를 생성자로 옮기지 않아 손으로 쓴다. */
    ProfileImageWriter(
            ProfileImageTable table,
            TransactionTemplate transaction,
            ProfileImageStore store,
            ProfileImageProperties properties,
            @Qualifier(ProfileImageConfig.NORMALIZER) ImageNormalizer normalizer,
            DecodeSlots decodeSlots,
            ProfileImageSigner signer,
            AccountWriteAccess accounts) {
        this.table = table;
        this.transaction = transaction;
        this.store = store;
        this.properties = properties;
        this.normalizer = normalizer;
        this.decodeSlots = decodeSlots;
        this.signer = signer;
        this.accounts = accounts;
    }

    /** 의도 기록 → 저장소 PUT → 짧은 트랜잭션 순서다. 저장소에 올린 키는 모두 먼저 DB에 적힌다. */
    ProfileImageResponse replace(UUID userId, MultipartParts parts) {
        // 본문을 읽고 이미지를 처리하기 전에 거절한다
        if (!table.isActiveAccount(userId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        if (!properties.storage().enabled()) {
            throw new BusinessException(ErrorCode.PROFILE_IMAGE_UNAVAILABLE);
        }
        // 자리는 파싱부터 인코딩까지만 잡는다. 임시 파일은 자리를 놓기 전에 지운다
        NormalizedImage image = decodeSlots.within(ErrorCode.PROFILE_IMAGE_BUSY, () -> {
            try (parts) {
                return normalizer.normalize(bytes(imagePart(parts.read())));
            }
        });
        String objectKey = "private/profile-images/" + UUID.randomUUID();
        table.recordIntent(objectKey, properties.intentGrace());
        put(objectKey, image);
        commit(userId, objectKey, image).ifPresent(this::deleteNow);
        return new ProfileImageResponse(signer.sign(objectKey).orElse(null));
    }

    /** 실패하면 의도 행을 남긴 채 끝낸다. 올라갔는지 모르는 객체는 유예 시간 뒤에 정리 작업이 지운다. */
    private void put(String objectKey, NormalizedImage image) {
        try {
            store.put(objectKey, image);
        } catch (SdkException e) {
            log.error("프로필 이미지를 저장소에 올리지 못했다: {}", objectKey, e);
            throw new BusinessException(ErrorCode.PROFILE_IMAGE_UNAVAILABLE);
        }
    }

    /** @return 바뀌기 전의 객체 키 */
    private Optional<String> commit(UUID userId, String objectKey, NormalizedImage image) {
        AtomicBoolean reachedCommit = new AtomicBoolean();
        try {
            return transaction.execute(status -> {
                table.limitLockWait();
                // 커밋까지 계정 행을 잠가, 겹친 탈퇴가 새 행을 본 뒤에 파기하게 한다
                accounts.requireActive(userId);
                // 정리 작업이 먼저 빌린 키는 곧 지워진다. 그 키를 가리키는 행을 만들지 않는다
                if (!table.reclaimIntent(objectKey)) {
                    log.warn("정리 작업이 먼저 가져간 키라 저장하지 않는다: {}", objectKey);
                    throw new BusinessException(ErrorCode.PROFILE_IMAGE_UNAVAILABLE);
                }
                Optional<String> oldKey = table.save(userId, objectKey, image);
                oldKey.ifPresent(table::enqueueDeletion);
                reachedCommit.set(true);
                return oldKey;
            });
        } catch (RuntimeException e) {
            // 커밋 전의 실패는 롤백이 확실하다. 커밋 중의 실패는 결과를 모르므로 객체를 지우지 않는다
            if (!reachedCommit.get()) {
                deleteNow(objectKey);
            }
            throw e instanceof DataAccessException failure ? busyIfLocked(failure, userId) : e;
        }
    }

    /** 파일 파트 image 하나만 받는다(계약 16 §2.1). 파일 이름은 파일 파트인지 가리는 데만 쓴다. */
    private static Part imagePart(List<Part> parts) {
        if (parts.size() != 1
                || !"image".equals(parts.getFirst().getName())
                || parts.getFirst().getSubmittedFileName() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return parts.getFirst();
    }

    private static byte[] bytes(Part part) {
        try (InputStream in = part.getInputStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("올린 파일을 읽지 못했다", e);
        }
    }

    /** 계정 상태는 보지 않는다. 이미지가 없어도 성공이다. */
    void remove(UUID userId) {
        Optional<String> removed;
        try {
            removed = transaction.execute(status -> {
                table.limitLockWait();
                Optional<String> objectKey = table.remove(userId);
                objectKey.ifPresent(table::enqueueDeletion);
                return objectKey;
            });
        } catch (DataAccessException exception) {
            throw busyIfLocked(exception, userId);
        }
        removed.ifPresent(this::deleteNow);
    }

    /** 커밋 뒤 바로 지워 본다. 실패해도 응답은 바꾸지 않는다. 키가 대기열에 남아 있다. */
    private void deleteNow(String objectKey) {
        try {
            if (store.deleteAll(List.of(objectKey)).contains(objectKey)) {
                table.markDeleted(List.of(objectKey), properties.intentGrace());
            }
        } catch (RuntimeException e) {
            log.warn("프로필 이미지 객체를 바로 지우지 못해 정리 작업에 맡긴다: {}", objectKey, e);
        }
    }

    /** 잠금 실패만 503으로 옮기고, 다른 DB 오류는 그대로 올려 500과 오류 로그로 남긴다. */
    private static RuntimeException busyIfLocked(DataAccessException exception, UUID userId) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && LOCK_FAILURES.contains(sql.getSQLState())) {
                log.warn("프로필 이미지 잠금을 잡지 못했다: 회원 {}, SQL state {}", userId, sql.getSQLState());
                return new BusinessException(ErrorCode.PROFILE_IMAGE_BUSY);
            }
        }
        return exception;
    }
}
