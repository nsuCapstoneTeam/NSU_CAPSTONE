package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;

/** 곡 업로드(04 §2)와 내 곡 목록(04 §1.2). 업로드 검사 순서는 ADR music_upload/04 §8을 따른다. */
@RequiredArgsConstructor
class MusicUploads {

    /** 목록의 {@code deletedItems} 상한(04 §1.2) */
    private static final int DELETED_ITEMS_LIMIT = 20;

    private final IdentityVerifications identities;

    private final UploadForm.Rules rules;

    private final UploadPolicy policy;

    private final AudioInspector inspector;

    private final MusicTransactions transactions;

    private final MusicTable table;

    private final RightsSuspensionRecords suspensions;

    private final UuidV7Generator ids;

    private final Clock clock;

    private final Duration writeWait;

    private final boolean storageEnabled;

    private final MusicRequestSlots slots;

    private final Duration rejectionPeriod;

    MusicListView list(UUID artistId) {
        return table.findOwnList(artistId, rejectionPeriod, DELETED_ITEMS_LIMIT);
    }

    MusicView upload(UUID artistId, FormParts parts) {
        return MusicTransactions.unlessConnectionWaitEnds(
                ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, () -> checkAndReceive(artistId, parts));
    }

    private MusicView checkAndReceive(UUID artistId, FormParts parts) {
        requireVerifiedArtist(artistId);
        if (!storageEnabled) {
            throw new BusinessException(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE);
        }
        // 닫는 순서가 반대라, 임시 파일을 지운 뒤에 파싱 자리를 놓는다
        try (MusicRequestSlots.Slot _ = slots.parseSlot(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE);
                parts) {
            return receive(artistId, parts);
        }
    }

    private MusicView receive(UUID artistId, FormParts parts) {
        UploadForm form = UploadForm.parse(parts.read(), rules);
        Measured measured = measure(form);
        // 쓰기와 재판정이 마감 하나를 나눠 쓴다
        return store(artistId, form, measured, Deadline.in(writeWait));
    }

    private MusicView store(UUID artistId, UploadForm form, Measured measured, Deadline deadline) {
        try {
            return judgeAndSave(artistId, form, measured, deadline);
        } catch (DuplicateKeyException e) {
            if (!MusicTable.isSameFileConflict(e)) {
                throw e;
            }
            // 잠금을 거치지 않은 쓰기가 같은 파일을 먼저 넣었다. 남은 시간 안에서 한 번만 다시 판정한다
            return judgeAndSave(artistId, form, measured, deadline);
        }
    }

    private MusicView judgeAndSave(UUID artistId, UploadForm form, Measured measured, Deadline deadline) {
        return transactions.write(deadline, ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            MusicTransactions.LockedMusicArtist artist = scope.lockArtist(artistId);
            Optional<MusicTable.LiveUpload> sameFile = table.findLiveUpload(artist, measured.sha256());
            UploadDecision decision = policy.decide(
                    sameFile.map(MusicTable.LiveUpload::upload),
                    suspensions.isRecorded(artistId, measured.sha256()),
                    table.isRejectedUpload(artist, measured.sha256(), rejectionPeriod),
                    table.countLiveSongs(artist),
                    measured.fingerprint(),
                    measured.content());
            return switch (decision) {
                case UploadDecision.ReturnExisting existing ->
                    sameFile.orElseThrow().view();
                case UploadDecision.Reject rejected -> throw new BusinessException(rejected.error());
                case UploadDecision.Create create -> save(scope, artist, form, measured.sha256(), create.content());
            };
        });
    }

    private MusicView save(
            MusicTransactions.Scope scope,
            MusicTransactions.LockedMusicArtist artist,
            UploadForm form,
            Sha256 sha256,
            ContentVerdict.Accepted content) {
        List<MusicTable.NewLicense> licenses = content.licenses().stream()
                .map(license ->
                        new MusicTable.NewLicense(ids.generate(), ObjectKey.rightsEvidence(UUID.randomUUID()), license))
                .toList();
        MusicTable.NewSong song = new MusicTable.NewSong(
                ids.generate(),
                form.title(),
                form.rights(),
                ObjectKey.aiSample(UUID.randomUUID()),
                content.audio(),
                form.file().size(),
                sha256,
                clock.instant(),
                licenses);
        scope.put(song.audioKey(), form.file(), content.audio().format().getContentType());
        for (MusicTable.NewLicense license : licenses) {
            scope.put(
                    license.key(),
                    license.content().file(),
                    license.content().format().getContentType());
        }
        table.insertUpload(artist, song);
        return created(song);
    }

    /** 본문을 읽기 전에 확인해, 올릴 수 없는 계정은 임시 파일을 만들지 않는다. */
    private void requireVerifiedArtist(UUID artistId) {
        requireActiveArtist(artistId);
        if (!identities.isVerifiedArtist(artistId)) {
            // isVerifiedArtist는 ACTIVE도 함께 본다. 그사이 정지됐으면 본인확인이 아니라 접근 거절이다
            requireActiveArtist(artistId);
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
        }
    }

    private void requireActiveArtist(UUID artistId) {
        if (!table.isActiveArtist(artistId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
    }

    /** 파일을 다시 읽는 측정은 잠금 밖에서 한다. */
    private Measured measure(UploadForm form) {
        try {
            List<MeasuredLicense> licenses = new ArrayList<>();
            for (IncomingFile license : form.licenseFiles()) {
                licenses.add(new MeasuredLicense(license, Sha256.of(license), EvidenceFormat.detect(license)));
            }
            UploadFingerprint fingerprint = new UploadFingerprint(
                    form.title(),
                    form.rights(),
                    licenses.stream().map(MeasuredLicense::sha256).toList());
            return new Measured(
                    Sha256.of(form.file()),
                    fingerprint,
                    policy.contentVerdict(inspector.inspect(form.file()), licenses));
        } catch (IOException e) {
            throw new UncheckedIOException("받은 파일을 읽지 못했다", e);
        }
    }

    private static MusicView created(MusicTable.NewSong song) {
        RightsDeclaration rights = song.rights();
        return new MusicView(
                song.musicId(),
                song.title().value(),
                rights.isCover(),
                rights.isOwnComposition(),
                rights.hasThirdPartyRights(),
                rights.isCollectivelyManaged(),
                new MusicView.Rights(RightsBasis.DECLARED, false, null, false),
                MusicView.AudioStatus.PROCESSING,
                MusicView.timestamp(song.createdAt()));
    }

    private record Measured(Sha256 sha256, UploadFingerprint fingerprint, ContentVerdict content) {}
}
