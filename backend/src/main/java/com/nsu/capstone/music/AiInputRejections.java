package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** AI가 입력을 거절한 음원을 처리한다(ADR music_upload/05). */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AiInputRejections {

    private final MusicTransactions transactions;

    private final MusicTable table;

    private final Duration writeWait;

    enum Outcome {
        DELETED,
        KEPT,
        NOT_APPLICABLE
    }

    Outcome reject(UUID musicId, long audioRevision) {
        return transactions.write(Deadline.in(writeWait), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            MusicTransactions.LockedMusicArtist artist =
                    scope.lockArtist(table.findArtistId(musicId).orElseThrow());
            table.markRevisionFailed(artist, musicId, audioRevision);
            table.deleteForRejectedInput(artist, musicId);
            table.findObjectKeys(artist, musicId).forEach(scope::deleteAfterCommit);
            return Outcome.DELETED;
        });
    }
}
