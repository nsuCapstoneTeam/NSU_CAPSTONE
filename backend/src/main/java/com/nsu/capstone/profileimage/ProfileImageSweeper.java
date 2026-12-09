package com.nsu.capstone.profileimage;

import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;

/** 삭제 대기열의 객체를 지운다. 지울 대상은 DB가 적은 키뿐이고, 늦은 업로드를 대비해 두 번 지운다(ADR profile_image/00 D8). */
@Slf4j
@Component
@RequiredArgsConstructor
class ProfileImageSweeper {

    /** 첫 삭제의 실패가 이 횟수를 넘으면 키를 남긴다 */
    private static final int QUIET_ATTEMPTS = 5;

    private final ProfileImageTable table;
    private final ProfileImageStore store;
    private final ProfileImageProperties properties;

    @Scheduled(
            scheduler = "profileImageSweepScheduler",
            fixedDelayString = "${profile-image.sweep-interval}",
            initialDelayString = "${profile-image.sweep-interval}")
    void sweep() {
        if (!properties.storage().enabled()) {
            return;
        }
        List<ClaimedDeletion> claimed = table.claimDue();
        if (claimed.isEmpty()) {
            return;
        }
        Set<String> deleted = delete(claimed);
        List<ClaimedDeletion> done = claimed.stream()
                .filter(one -> deleted.contains(one.objectKey()))
                .toList();
        table.markDeleted(keys(done, false), properties.intentGrace());
        table.forget(keys(done, true));
        claimed.stream()
                .filter(one -> !deleted.contains(one.objectKey()))
                .filter(one -> !one.deletedBefore() && one.attempts() > QUIET_ATTEMPTS)
                .forEach(one -> log.warn("프로필 이미지 객체를 여러 번 지우지 못했다: {}", one.objectKey()));
    }

    /** 저장소 장애는 삼킨다. 빌릴 때 다음 시각을 이미 미뤄 두었다. */
    private Set<String> delete(List<ClaimedDeletion> claimed) {
        try {
            return store.deleteAll(
                    claimed.stream().map(ClaimedDeletion::objectKey).toList());
        } catch (SdkException e) {
            log.warn("프로필 이미지 객체 삭제 요청이 실패했다: {}개", claimed.size(), e);
            return Set.of();
        }
    }

    private static List<String> keys(List<ClaimedDeletion> deletions, boolean deletedBefore) {
        return deletions.stream()
                .filter(one -> one.deletedBefore() == deletedBefore)
                .map(ClaimedDeletion::objectKey)
                .toList();
    }
}
