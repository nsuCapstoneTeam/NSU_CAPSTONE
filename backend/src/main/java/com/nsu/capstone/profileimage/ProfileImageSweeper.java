package com.nsu.capstone.profileimage;

import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 삭제 대기열의 객체를 지운다. 지울 대상은 DB가 적은 키뿐이고, 늦은 업로드를 대비해 두 번 지운다(ADR profile_image/00 D8). */
@Component
@RequiredArgsConstructor
class ProfileImageSweeper {

    private final ProfileImageTable table;
    private final ProfileImageStore store;
    private final ProfileImageProperties properties;

    @Scheduled(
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
        Set<String> deleted =
                store.deleteAll(claimed.stream().map(ClaimedDeletion::objectKey).toList());
        List<ClaimedDeletion> done =
                claimed.stream().filter(one -> deleted.contains(one.objectKey())).toList();
        table.markDeleted(keys(done, false), properties.intentGrace());
        table.forget(keys(done, true));
    }

    private static List<String> keys(List<ClaimedDeletion> deletions, boolean deletedBefore) {
        return deletions.stream()
                .filter(one -> one.deletedBefore() == deletedBefore)
                .map(ClaimedDeletion::objectKey)
                .toList();
    }
}
