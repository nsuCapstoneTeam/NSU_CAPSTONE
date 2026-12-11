package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;

/** 아티스트의 곡 삭제(04 §1.3). 검사 순서와 동시성은 ADR music_upload/09 §3·§4를 따른다. */
@RequiredArgsConstructor
class MusicDeletions {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("\\p{XDigit}{8}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{12}");

    private final MusicTransactions transactions;

    private final MusicTable table;

    private final Duration writeWait;

    /** 저장소를 끈 서버는 DB만 바꾸고, 저장소를 켜면 정리 작업이 지운다(ADR music_upload/09 §5). */
    private final boolean isStorageEnabled;

    void delete(UUID artistId, String musicId) {
        MusicTransactions.unlessConnectionWaitEnds(ErrorCode.MUSIC_DELETE_BUSY, () -> deleteOwnSong(artistId, musicId));
    }

    private Void deleteOwnSong(UUID artistId, String musicId) {
        UUID songId = parseMusicId(musicId);
        return transactions.write(Deadline.in(writeWait), ErrorCode.MUSIC_DELETE_BUSY, scope -> {
            MusicTransactions.LockedMusicArtist artist = scope.lockArtistOfAnyStatus(artistId);
            if (!table.deleteByArtist(artist, songId)) {
                // 행이 있는데 중단되지 않았으면 잠금 규칙 밖의 변경이 끼어든 것이라 404로 답한다
                boolean isSuspended = table.isLiveSongSuspended(artist, songId).orElse(false);
                throw new BusinessException(
                        isSuspended ? ErrorCode.MUSIC_RIGHTS_SUSPENDED : ErrorCode.MUSIC_NOT_FOUND);
            }
            // 잠금 안에서 읽어, 먼저 커밋된 등록 정보 제출의 새 등록증도 지운다
            if (isStorageEnabled) {
                table.findObjectKeys(List.of(songId)).values().forEach(keys -> keys.forEach(scope::deleteAfterCommit));
            }
            return null;
        });
    }

    /** 정규형 UUID(8-4-4-4-12자리)만 받는다. {@code CopyrightRegistrations}와 같은 검사다. */
    private static UUID parseMusicId(String raw) {
        if (!CANONICAL_UUID.matcher(raw).matches()) {
            throw new BusinessException(ErrorCode.INVALID_MUSIC_ID);
        }
        return UUID.fromString(raw);
    }
}
