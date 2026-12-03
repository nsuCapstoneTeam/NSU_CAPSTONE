package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import com.nsu.capstone.verification.identity.RegistryMatchIdentity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;

/** 저작권 등록 정보 제출(04 §3). 검사 순서는 ADR music_upload/04 §8을 따른다. */
@RequiredArgsConstructor
class CopyrightRegistrations {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("\\p{XDigit}{8}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{12}");

    private final IdentityVerifications identities;

    private final CopyrightRegistry registry;

    private final MusicTransactions transactions;

    private final MusicTable table;

    private final Clock clock;

    private final Duration writeWait;

    private final MusicRequestSlots slots;

    private final long maxCertificateBytes;

    private final RegistryLookupQuota lookups;

    MusicView submit(UUID artistId, String musicId, FormParts parts) {
        return MusicTransactions.unlessConnectionWaitEnds(
                ErrorCode.COPYRIGHT_REGISTRATION_BUSY, () -> checkAndRegister(artistId, musicId, parts));
    }

    private MusicView checkAndRegister(UUID artistId, String musicId, FormParts parts) {
        requireActiveArtist(artistId);
        UUID songId = parseMusicId(musicId);
        MusicTable.OwnSong song = requireOwnSong(artistId, songId);
        // 닫는 순서가 반대라, 임시 파일을 지운 뒤에 파싱 자리를 놓는다
        try (MusicRequestSlots.Slot _ = slots.parseSlot(ErrorCode.COPYRIGHT_REGISTRATION_BUSY);
                parts) {
            return receive(artistId, song, parts);
        }
    }

    private MusicView receive(UUID artistId, MusicTable.OwnSong song, FormParts parts) {
        UUID songId = song.view().musicId();
        RegistrationForm form = RegistrationForm.parse(parts.read());
        RegistryMatchIdentity.Named identity = namedIdentity(artistId);
        requireNotSuspended(song);
        EvidenceFormat format = certificateFormat(form.certificate());
        requireNumberUnused(artistId, songId, form.number());
        // 형식이 틀리거나 앞 검사에 걸린 요청은 세지 않도록 조회 바로 앞에서 센다
        lookups.count(artistId);
        RegistryLookup.Found found = matchedRecord(form.number(), song, identity);
        Deadline deadline = Deadline.in(writeWait);
        try (MusicRequestSlots.Slot _ = slots.writePermit(deadline, ErrorCode.COPYRIGHT_REGISTRATION_BUSY)) {
            return save(artistId, songId, form, format, identity, found.source(), deadline);
        } catch (DuplicateKeyException e) {
            // 잠금을 거치지 않은 쓰기가 같은 번호를 먼저 남겼다
            if (MusicTable.isRegistrationNumberConflict(e)) {
                throw new BusinessException(ErrorCode.COPYRIGHT_REGISTRATION_ALREADY_USED);
            }
            throw e;
        }
    }

    private MusicView save(
            UUID artistId,
            UUID songId,
            RegistrationForm form,
            EvidenceFormat format,
            RegistryMatchIdentity.Named identity,
            RegistrySource source,
            Deadline deadline) {
        return transactions.write(deadline, ErrorCode.COPYRIGHT_REGISTRATION_BUSY, scope -> {
            MusicTransactions.LockedMusicArtist artist = scope.lockArtist(artistId);
            // 조회하는 사이 바뀌었을 수 있어 잠금 안에서 다시 확인한다
            requireNotSuspended(requireOwnSong(artistId, songId));
            requireNumberUnused(artistId, songId, form.number());
            table.findCertificateKey(artist, songId).ifPresent(scope::deleteAfterCommit);
            ObjectKey certificate = ObjectKey.rightsEvidence(UUID.randomUUID());
            scope.put(certificate, form.certificate(), format.getContentType());
            table.recordRegistration(
                    artist,
                    new MusicTable.Registration(
                            songId,
                            form.number(),
                            clock.instant(),
                            identity.ref().verificationId(),
                            certificate,
                            source));
            return requireOwnSong(artistId, songId).view();
        });
    }

    /** 정규형 UUID(8-4-4-4-12자리)만 받는다. {@code ArtistReadAccess.parseArtistId}와 같은 검사지만 에러 코드가 다르다. */
    private static UUID parseMusicId(String raw) {
        if (!CANONICAL_UUID.matcher(raw).matches()) {
            throw new BusinessException(ErrorCode.INVALID_MUSIC_ID);
        }
        return UUID.fromString(raw);
    }

    private RegistryMatchIdentity.Named namedIdentity(UUID artistId) {
        return switch (identities.registryMatchIdentity(artistId)) {
            case RegistryMatchIdentity.Named named -> named;
            case RegistryMatchIdentity.NameUnavailable _ ->
                throw new BusinessException(ErrorCode.IDENTITY_NAME_UNAVAILABLE);
            case RegistryMatchIdentity.NotVerified _ -> {
                // 검사 2 뒤에 정지됐으면 본인확인이 아니라 접근 거절이다(ADR music_upload/04 §8)
                requireActiveArtist(artistId);
                throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
            }
        };
    }

    private MusicTable.OwnSong requireOwnSong(UUID artistId, UUID songId) {
        return table.findOwnSong(artistId, songId).orElseThrow(() -> new BusinessException(ErrorCode.MUSIC_NOT_FOUND));
    }

    private static void requireNotSuspended(MusicTable.OwnSong song) {
        if (song.view().rights().isSuspended()) {
            throw new BusinessException(ErrorCode.MUSIC_RIGHTS_SUSPENDED);
        }
    }

    private void requireNumberUnused(UUID artistId, UUID songId, RegistrationNumber number) {
        if (table.isRegistrationNumberUsed(artistId, songId, number)) {
            throw new BusinessException(ErrorCode.COPYRIGHT_REGISTRATION_ALREADY_USED);
        }
    }

    private void requireActiveArtist(UUID artistId) {
        if (!table.isActiveArtist(artistId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
    }

    private EvidenceFormat certificateFormat(IncomingFile certificate) {
        try {
            EvidenceFormat format = EvidenceFormat.detect(certificate)
                    .orElseThrow(() -> new BusinessException(ErrorCode.UNSUPPORTED_CERTIFICATE_FORMAT));
            if (certificate.size() > maxCertificateBytes) {
                throw new BusinessException(ErrorCode.CERTIFICATE_TOO_LARGE);
            }
            return format;
        } catch (IOException e) {
            throw new UncheckedIOException("받은 파일을 읽지 못했다", e);
        }
    }

    /** 등록부를 조회해, 곡과 본인확인 이름에 맞는 레코드를 돌려준다. */
    private RegistryLookup.Found matchedRecord(
            RegistrationNumber number, MusicTable.OwnSong song, RegistryMatchIdentity.Named identity) {
        return switch (registry.lookup(number)) {
            case RegistryLookup.Found found
            when RegistryMatch.isMatched(
                    found.record(), new MusicTitle(song.view().title()), identity.name()) -> found;
            case RegistryLookup.Found _, RegistryLookup.NotFound _ ->
                throw new BusinessException(ErrorCode.COPYRIGHT_REGISTRATION_MISMATCH);
            case RegistryLookup.Unavailable _ -> throw new BusinessException(ErrorCode.COPYRIGHT_REGISTRY_UNAVAILABLE);
        };
    }
}
