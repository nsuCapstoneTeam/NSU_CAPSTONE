package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.ErrorCode;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;

/** 업로드 판정(04 §2.2·§2.3). DB와 저장소를 쓰지 않는다. */
@RequiredArgsConstructor
final class UploadPolicy {

    /** 삭제하지 않은 곡의 상한(SSOT AI-032, 04 §2.2). 설정값이 아니다. */
    private static final int MAX_LIVE_SONGS = 3;

    private final Duration minDuration;
    private final Duration maxDuration;
    private final long maxLicenseBytes;

    UploadDecision decide(
            Optional<ExistingUpload> sameFile,
            boolean isSuspensionRecorded,
            boolean isRejectedUpload,
            int liveSongCount,
            UploadFingerprint requested,
            ContentVerdict content) {
        if (sameFile.isPresent()) {
            ExistingUpload existing = sameFile.get();
            return existing.fingerprint().equals(requested)
                    ? new UploadDecision.ReturnExisting(existing.musicId())
                    : new UploadDecision.Reject(ErrorCode.MUSIC_ALREADY_UPLOADED);
        }
        if (isSuspensionRecorded) {
            return new UploadDecision.Reject(ErrorCode.MUSIC_RIGHTS_SUSPENDED);
        }
        if (isRejectedUpload) {
            return new UploadDecision.Reject(ErrorCode.MUSIC_AUDIO_REJECTED);
        }
        if (liveSongCount >= MAX_LIVE_SONGS) {
            return new UploadDecision.Reject(ErrorCode.MUSIC_LIMIT_EXCEEDED);
        }
        return switch (content) {
            case ContentVerdict.Accepted accepted -> new UploadDecision.Create(accepted);
            case ContentVerdict.Rejected rejected -> new UploadDecision.Reject(rejected.error());
        };
    }

    ContentVerdict contentVerdict(Optional<AudioFacts> audio, List<MeasuredLicense> licenses) {
        if (audio.isEmpty()) {
            return new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_AUDIO_FORMAT);
        }
        AudioFacts facts = audio.get();
        Duration duration = Duration.of(facts.durationMicros(), ChronoUnit.MICROS);
        if (duration.compareTo(minDuration) < 0 || duration.compareTo(maxDuration) > 0) {
            return new ContentVerdict.Rejected(ErrorCode.AUDIO_DURATION_OUT_OF_RANGE);
        }
        List<ContentVerdict.License> accepted = new ArrayList<>();
        for (MeasuredLicense license : licenses) {
            if (license.format().isEmpty()) {
                return new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_LICENSE_FORMAT);
            }
            if (license.file().size() > maxLicenseBytes) {
                return new ContentVerdict.Rejected(ErrorCode.LICENSE_TOO_LARGE);
            }
            accepted.add(new ContentVerdict.License(
                    license.file(), license.sha256(), license.format().get()));
        }
        return new ContentVerdict.Accepted(facts, List.copyOf(accepted));
    }
}
