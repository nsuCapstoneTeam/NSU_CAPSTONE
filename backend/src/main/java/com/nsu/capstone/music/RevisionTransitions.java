package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;

/** AI 등록이 {@code processing_status}를 쓰는 유일한 곳(ADR music_upload/06 §10) */
@RequiredArgsConstructor
class RevisionTransitions {

    private final MusicTransactions transactions;

    private final MusicTable songs;

    private final AudioRegistrationTable attempts;

    private final Duration writeWait;

    private final boolean notifyOnActivate;

    /** {@code profile}은 ready를 확정한 응답의 값이다. */
    Outcome activate(ClaimedRevision claimed, Optional<Sha256> profile) {
        return underArtistLock(claimed, artist -> {
            if (!songs.activateRevision(artist, claimed.ref())) {
                return releaseOnly(claimed);
            }
            attempts.markActive(claimed, profile, notifyOnActivate);
            return Outcome.APPLIED;
        });
    }

    Outcome fail(ClaimedRevision claimed) {
        return underArtistLock(claimed, artist -> {
            if (!songs.failRevision(artist, claimed.ref())) {
                return releaseOnly(claimed);
            }
            attempts.markFailed(claimed);
            return Outcome.APPLIED;
        });
    }

    private Outcome releaseOnly(ClaimedRevision claimed) {
        attempts.release(claimed);
        return Outcome.NOT_APPLICABLE;
    }

    /**
     * 쓰기 허가({@code MusicTransactions.write}가 잡는다), 아티스트의 곡 쓰기 잠금, 점유 행 잠금 순서로 잡는다. 점유를 잃었으면 {@code write}를
     * 부르지 않는다. DB 연결을 기다리다 만 것도 쓰기 허가·잠금 대기처럼 {@code MUSIC_UPLOAD_UNAVAILABLE}이다.
     */
    private Outcome underArtistLock(
            ClaimedRevision claimed, Function<MusicTransactions.LockedMusicArtist, Outcome> write) {
        return MusicTransactions.unlessConnectionWaitEnds(
                ErrorCode.MUSIC_UPLOAD_UNAVAILABLE,
                () -> transactions.write(Deadline.in(writeWait), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                    MusicTransactions.LockedMusicArtist artist = scope.lockArtist(claimed.artistId());
                    return attempts.lockOwned(claimed) ? write.apply(artist) : Outcome.LEASE_LOST;
                }));
    }

    enum Outcome {
        APPLIED,
        /** revision이 조건에 맞지 않아 점유만 풀었다 */
        NOT_APPLICABLE,
        /** 다른 작업자가 넘겨받아 아무것도 바꾸지 않았다 */
        LEASE_LOST
    }
}
