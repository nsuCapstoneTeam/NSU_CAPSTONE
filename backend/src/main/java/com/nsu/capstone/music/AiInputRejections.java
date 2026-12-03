package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.music.domain.RightsBasis;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** AI가 입력을 거절한 음원을 처리한다(ADR music_upload/05). */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AiInputRejections {

    private final MusicTransactions transactions;

    private final MusicTable table;

    private final MusicRequestSlots slots;

    private final Duration writeWait;

    private final boolean isDeleteEnabled;

    enum Outcome {
        DELETED,
        KEPT,
        NOT_APPLICABLE
    }

    Outcome reject(UUID musicId, long audioRevision) {
        // 쓰기 허가와 잠금이 마감 하나를 나눠 쓴다
        Deadline deadline = Deadline.in(writeWait);
        Judgement judgement;
        try {
            // 바깥 트랜잭션은 호출자 버그다. 허가를 기다리면 "다시 불러도 된다"는 예외로 끝날 수 있다
            MusicTransactions.requireNoOuterTransaction();
            try (MusicRequestSlots.Slot permit = slots.writePermit(deadline, ErrorCode.MUSIC_UPLOAD_UNAVAILABLE)) {
                judgement = transactions.write(
                        deadline, ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> apply(scope, musicId, audioRevision));
            }
        } catch (RuntimeException e) {
            // 커밋 결과를 모르면 곡은 삭제됐는데 객체가 남을 수 있어 어느 곡인지 남긴다
            log.warn("AI 입력 거절을 끝내지 못했다: musicId={}, audioRevision={}", musicId, audioRevision);
            throw e;
        }
        // 커밋한 뒤에 남긴다. 롤백했거나 커밋 결과를 모르면 결과 줄이 없다
        log.info(
                "AI 입력 거절을 처리했다: musicId={}, audioRevision={}, result={}{}",
                musicId,
                audioRevision,
                judgement.outcome(),
                judgement.keepReason() == null ? "" : ", reason=" + judgement.keepReason());
        return judgement.outcome();
    }

    private Judgement apply(MusicTransactions.Scope scope, UUID musicId, long audioRevision) {
        Optional<UUID> owner = table.findArtistId(musicId);
        if (owner.isEmpty()) {
            return Judgement.NOT_APPLICABLE;
        }
        MusicTransactions.LockedMusicArtist artist = scope.lockArtistOfAnyStatus(owner.get());
        if (!table.markRevisionFailed(artist, musicId, audioRevision)) {
            return Judgement.NOT_APPLICABLE;
        }
        MusicTable.RejectedSong song = table.findRejectedSong(artist, musicId, audioRevision);
        if (song.isDeleted()) {
            return Judgement.NOT_APPLICABLE;
        }
        KeepReason keepReason = keepReason(song, audioRevision);
        if (keepReason != null) {
            return new Judgement(Outcome.KEPT, keepReason);
        }
        table.deleteForRejectedInput(artist, musicId);
        // shortcut: 지우지 못한 객체는 WARN만 남는다, NSU-103의 정리 작업이 생기면 다시 본다
        table.findObjectKeys(artist, musicId).forEach(scope::deleteAfterCommit);
        return new Judgement(Outcome.DELETED, null);
    }

    /** 지우지 않는 이유. 지울 곡이면 null이다(ADR §5). */
    private KeepReason keepReason(MusicTable.RejectedSong song, long audioRevision) {
        if (!isDeleteEnabled) {
            return KeepReason.DISABLED;
        }
        if (song.isSuspended()) {
            return KeepReason.SUSPENDED;
        }
        if (song.basis() == RightsBasis.DEMO_SEED) {
            return KeepReason.DEMO_SEED;
        }
        if (song.hasActiveRevision()) {
            return KeepReason.HAS_ACTIVE;
        }
        if (song.latestRevision() != audioRevision) {
            return KeepReason.NOT_LATEST;
        }
        // 시작 검사는 지금 설정만 본다. 길이를 넓혔던 때 받은 곡은 AI의 길이 거절일 수 있다
        Duration duration = song.rejectedDuration();
        boolean isOutOfRange = duration.compareTo(MusicProperties.AiRejection.SHORTEST_ACCEPTED_AUDIO) < 0
                || duration.compareTo(MusicProperties.AiRejection.LONGEST_ACCEPTED_AUDIO) > 0;
        return isOutOfRange ? KeepReason.OUT_OF_RANGE : null;
    }

    private enum KeepReason {
        DISABLED,
        SUSPENDED,
        DEMO_SEED,
        HAS_ACTIVE,
        NOT_LATEST,
        OUT_OF_RANGE
    }

    private record Judgement(Outcome outcome, KeepReason keepReason) {

        private static final Judgement NOT_APPLICABLE = new Judgement(Outcome.NOT_APPLICABLE, null);
    }
}
