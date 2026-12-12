package com.nsu.capstone.stageplan;

import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.application.EventAccess.Operation;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.image.DecodeSlots;
import com.nsu.capstone.global.image.ImageNormalizer;
import com.nsu.capstone.global.image.NormalizedImage;
import com.nsu.capstone.global.web.MultipartParts;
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
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * 도면을 바꾸고 지우는 순서를 정한다. 트랜잭션 안에서는 저장소를 부르지 않는다(ADR event_stage_plan/00 D7·D8).
 *
 * <p>shortcut: 프로필 이미지 저장·서명·정리 코드를 복사했다, 세 번째 파일 기능을 만들 때 global로 합친다
 */
@Slf4j
@Component
class StagePlanWriter {

    /** PostgreSQL SQL state: lock_timeout 초과(55P03), 교착(40P01) */
    private static final Set<String> LOCK_FAILURES = Set.of("55P03", "40P01");

    private final StagePlanTable table;
    private final TransactionTemplate transaction;
    private final StagePlanStore store;
    private final StagePlanProperties properties;
    private final ImageNormalizer normalizer;
    private final DecodeSlots decodeSlots;
    private final UploadSlots uploadSlots;
    private final StagePlanSigner signer;
    private final EventAccess access;

    /** 정규화기 빈이 기본 후보가 아니라서 이름을 지정해야 한다. Lombok은 매개변수의 @Qualifier를 생성자로 옮기지 않아 손으로 쓴다. */
    StagePlanWriter(
            StagePlanTable table,
            TransactionTemplate transaction,
            StagePlanStore store,
            StagePlanProperties properties,
            @Qualifier(StagePlanConfig.NORMALIZER) ImageNormalizer normalizer,
            DecodeSlots decodeSlots,
            UploadSlots uploadSlots,
            StagePlanSigner signer,
            EventAccess access) {
        this.table = table;
        this.transaction = transaction;
        this.store = store;
        this.properties = properties;
        this.normalizer = normalizer;
        this.decodeSlots = decodeSlots;
        this.uploadSlots = uploadSlots;
        this.signer = signer;
        this.access = access;
    }

    /** 행사 확인 → 자리 → 정규화 → 의도 기록 → 저장소 PUT → 짧은 트랜잭션 순서다. 저장소에 올린 키는 모두 먼저 DB에 적힌다. */
    StagePlanResponse replace(UUID eventId, UUID userId, MultipartParts parts) {
        // 본문을 읽고 이미지를 처리하기 전에 거절한다. 행 잠금은 이 짧은 트랜잭션이 끝나면 풀린다
        locked(() -> transaction.executeWithoutResult(status -> {
            table.limitLockWait();
            access.load(eventId, userId, Operation.UPDATE);
        }));
        if (!properties.storage().enabled()) {
            throw new BusinessException(ErrorCode.STAGE_PLAN_UNAVAILABLE);
        }
        String objectKey = "private/event-stage-plans/" + UUID.randomUUID();
        // 올리기 자리는 저장소 PUT이 끝날 때까지, 디코딩 자리는 파싱부터 인코딩까지만 쥔다
        // 이미지는 이 안에서만 쥐고 길이만 내보낸다. 이후 짧은 트랜잭션과 응답 만들기가 배열을 붙들지 않는다(ADR D4 "메모리")
        int byteSize = uploadSlots.within(ErrorCode.STAGE_PLAN_BUSY, () -> {
            NormalizedImage normalized = decodeSlots.within(ErrorCode.STAGE_PLAN_BUSY, () -> {
                try (parts) {
                    return normalizer.normalize(bytes(filePart(parts.read())));
                }
            });
            table.recordIntent(objectKey, properties.intentGrace());
            put(objectKey, normalized);
            return normalized.byteSize();
        });
        commit(eventId, userId, objectKey, byteSize).ifPresent(this::deleteNow);
        return StagePlanResponse.of(byteSize, signer.sign(objectKey).orElse(null));
    }

    /** 행사 상태와 시작 여부는 보지 않는다. 도면이 없어도, 저장소를 꺼도 성공이다. */
    void remove(UUID eventId, UUID userId) {
        Optional<String> removed = locked(() -> transaction.execute(status -> {
            table.limitLockWait();
            access.load(eventId, userId, Operation.DELETE);
            // 키는 트리거가 대기열에 넣는다
            return table.remove(eventId);
        }));
        removed.ifPresent(this::deleteNow);
    }

    /** 실패하면 의도 행을 남긴 채 끝낸다. 올라갔는지 모르는 객체는 유예 시간 뒤에 정리 작업이 지운다. */
    private void put(String objectKey, NormalizedImage image) {
        try {
            store.put(objectKey, image);
        } catch (SdkException e) {
            log.error("무대 도면을 저장소에 올리지 못했다: {}", objectKey, e);
            throw new BusinessException(ErrorCode.STAGE_PLAN_UNAVAILABLE);
        }
    }

    /** @return 바뀌기 전의 객체 키 */
    private Optional<String> commit(UUID eventId, UUID userId, String objectKey, int byteSize) {
        AtomicBoolean reachedCommit = new AtomicBoolean();
        try {
            return locked(() -> transaction.execute(status -> {
                table.limitLockWait();
                // 커밋까지 행사 행을 잠가, 겹친 삭제가 새 행을 본 뒤에 파기하게 한다
                access.load(eventId, userId, Operation.UPDATE);
                // 정리 작업이 먼저 빌린 키는 곧 지워진다. 그 키를 가리키는 행을 만들지 않는다
                if (!table.reclaimIntent(objectKey)) {
                    log.warn("정리 작업이 먼저 가져간 키라 저장하지 않는다: {}", objectKey);
                    throw new BusinessException(ErrorCode.STAGE_PLAN_UNAVAILABLE);
                }
                Optional<String> oldKey = table.save(eventId, objectKey, byteSize);
                reachedCommit.set(true);
                return oldKey;
            }));
        } catch (RuntimeException e) {
            // 커밋 전의 실패는 롤백이 확실하다. 커밋 중의 실패는 결과를 모르므로 객체를 지우지 않는다
            if (!reachedCommit.get()) {
                deleteNow(objectKey);
            }
            throw e;
        }
    }

    /** 파일 파트 file 하나만 받는다(계약 20 §2.1). 파일 이름은 파일 파트인지 가리는 데만 쓴다. */
    private static Part filePart(List<Part> parts) {
        if (parts.size() != 1
                || !"file".equals(parts.getFirst().getName())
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

    /** 커밋 뒤 바로 지워 본다. 실패해도 응답은 바꾸지 않는다. 키가 대기열에 남아 있다. */
    private void deleteNow(String objectKey) {
        try {
            if (store.deleteAll(List.of(objectKey)).contains(objectKey)) {
                table.markDeleted(List.of(objectKey), properties.intentGrace());
            }
        } catch (RuntimeException e) {
            log.warn("무대 도면 객체를 바로 지우지 못해 정리 작업에 맡긴다: {}", objectKey, e);
        }
    }

    /** 잠금 실패만 503으로 옮기고, 다른 오류는 그대로 올려 500과 오류 로그로 남긴다. */
    private static void locked(Runnable work) {
        locked(() -> {
            work.run();
            return null;
        });
    }

    private static <T> T locked(java.util.function.Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && LOCK_FAILURES.contains(sql.getSQLState())) {
                    log.warn("무대 도면 잠금을 잡지 못했다: SQL state {}", sql.getSQLState());
                    throw new BusinessException(ErrorCode.STAGE_PLAN_BUSY);
                }
            }
            throw e;
        }
    }
}
