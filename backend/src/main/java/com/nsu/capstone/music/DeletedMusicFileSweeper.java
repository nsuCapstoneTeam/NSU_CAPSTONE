package com.nsu.capstone.music;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

/** 삭제한 곡의 파일을 지우고 표시한다(ADR music_upload/09 §5). 표시는 이 작업만 한다. */
@Slf4j
@RequiredArgsConstructor
class DeletedMusicFileSweeper {

    private final DeletedMusicFiles files;
    private final MusicTable table;
    private final PrivateObjectStore store;
    private final int batchSize;

    /** 저장소를 끈 서버는 곡을 맡지 않는다. 저장소를 켜면 행 상태로 밀린 곡을 찾는다. */
    private final boolean isStorageEnabled;

    @Scheduled(
            scheduler = "deletedMusicFileSweepScheduler",
            fixedDelayString = "${music.deleted-file-sweep.interval}",
            initialDelayString = "${music.deleted-file-sweep.interval}")
    void sweep() {
        if (!isStorageEnabled) {
            return;
        }
        List<DeletedMusicFiles.ClaimedSong> claimed = files.claim(batchSize);
        if (claimed.isEmpty()) {
            return;
        }
        List<UUID> musicIds =
                claimed.stream().map(DeletedMusicFiles.ClaimedSong::musicId).toList();
        Map<UUID, List<ObjectKey>> keys = table.findObjectKeys(musicIds);
        Set<ObjectKey> deleted = delete(keys.values().stream().flatMap(Collection::stream).toList());
        files.markPurged(musicIds.stream()
                .filter(id -> deleted.containsAll(keys.getOrDefault(id, List.of())))
                .toList());
    }

    /** 예상하지 못한 예외도 아무것도 지우지 못한 것으로 본다. 빌릴 때 다음 시각을 이미 미뤄 두었다. */
    private Set<ObjectKey> delete(List<ObjectKey> keys) {
        try {
            return store.delete(keys);
        } catch (RuntimeException e) {
            log.warn("삭제한 곡의 파일을 지우지 못했다. 키 {}개", keys.size(), e);
            return Set.of();
        }
    }
}
