package com.nsu.capstone.music;

import com.nsu.capstone.music.domain.RightsBasis;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 곡 표의 SQL은 여기에만 둔다. 쓰기는 아티스트의 곡 쓰기 잠금을 잡은 증표를 받는다. */
@RequiredArgsConstructor
class MusicTable {

    private static final String SAME_FILE_UNIQUE_INDEX = "uk_music_artist_upload_sha256";

    private static final String REGISTRATION_NUMBER_UNIQUE_INDEX = "uk_music_artist_registration_number";

    /** 곡 응답을 만드는 칸. 음원 상태는 revision 1의 것이다. */
    private static final String SELECT_SONG = """
            SELECT m.id, m.title, m.is_cover, m.is_own_composition, m.has_third_party_rights,
                m.is_collectively_managed, m.rights_basis, m.rights_warranty_version,
                m.registration_number IS NOT NULL AS is_registration_matched, m.registration_registry,
                m.suspended_at IS NOT NULL AS is_suspended, m.created_at, r.processing_status
            FROM music m
            JOIN music_audio_revisions r ON r.music_id = m.id AND r.audio_revision = 1
            """;

    private final JdbcClient jdbc;

    /** 잠금 없이 읽는다. 쓰기 트랜잭션은 계정 행을 잠그고 다시 확인한다. */
    boolean isActiveArtist(UUID userId) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :id AND role = 'ARTIST' AND status = 'ACTIVE'")
                .param("id", userId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 이 아티스트가 같은 파일로 만든, 삭제하지 않은 곡 */
    Optional<LiveUpload> findLiveUpload(MusicTransactions.LockedMusicArtist artist, Sha256 sha256) {
        return jdbc.sql(SELECT_SONG
                        + "WHERE m.artist_id = :artistId AND m.upload_sha256 = :sha256 AND m.deleted_at IS NULL")
                .param("artistId", artist.getArtistId())
                .param("sha256", bytes(sha256))
                .query((rs, rowNum) -> liveUpload(rs))
                .optional();
    }

    /** 이 아티스트가 올린, 삭제하지 않은 곡. 잠금 없이도 읽는다. 쓰기 트랜잭션은 잠금 안에서 다시 읽는다. */
    Optional<OwnSong> findOwnSong(UUID artistId, UUID musicId) {
        return jdbc.sql(SELECT_SONG + "WHERE m.id = :musicId AND m.artist_id = :artistId AND m.deleted_at IS NULL")
                .param("musicId", musicId)
                .param("artistId", artistId)
                .query((rs, rowNum) -> new OwnSong(view(rs)))
                .optional();
    }

    /** 이 아티스트의 곡 목록(04 §1.2). 두 목록이 같은 시점이도록 문장 하나로 읽는다. */
    MusicListView findOwnList(UUID artistId, Duration period, int deletedLimit) {
        List<MusicView> items = new ArrayList<>();
        List<MusicListView.DeletedSong> deletedItems = new ArrayList<>();
        // shortcut: 그 아티스트의 FAILED revision을 모두 훑는다, 자동 삭제를 켤 때(music_upload/05 §12) 다시 본다
        jdbc.sql("""
                        SELECT 'ITEM' AS list, s.*, NULL AS deleted_reason, NULL AS deleted_at
                        FROM (
                        """ + SELECT_SONG + """
                        WHERE m.artist_id = :artistId AND m.deleted_at IS NULL) s
                        UNION ALL
                        (SELECT 'DELETED', m.id, m.title, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL,
                            m.deleted_reason, m.deleted_at
                        FROM music_audio_revisions r
                        -- 거절한 revision은 삭제하며 올린 번호의 바로 앞이다
                        JOIN music m ON m.id = r.music_id AND r.audio_revision = m.audio_revision - 1
                        WHERE r.artist_id = :artistId AND r.processing_status = 'FAILED'
                            AND m.artist_id = :artistId AND m.deleted_reason = 'AI_INPUT_REJECTED'
                            AND m.deleted_at > now() - CAST(:period AS interval)
                        ORDER BY m.deleted_at DESC, m.id DESC
                        LIMIT :deletedLimit)
                        ORDER BY list, deleted_at DESC, created_at DESC, id DESC
                        """)
                .param("artistId", artistId)
                .param("period", period.toMillis() + " milliseconds")
                .param("deletedLimit", deletedLimit)
                .query(rs -> {
                    if (rs.getString("list").equals("ITEM")) {
                        items.add(view(rs));
                    } else {
                        deletedItems.add(new MusicListView.DeletedSong(
                                rs.getObject("id", UUID.class),
                                rs.getString("title"),
                                MusicListView.DeletedReason.valueOf(rs.getString("deleted_reason")),
                                MusicView.timestamp(rs.getObject("deleted_at", OffsetDateTime.class)
                                        .toInstant())));
                    }
                });
        return new MusicListView(items, deletedItems);
    }

    /** 이 아티스트의 삭제하지 않은 다른 곡이 그 등록번호를 쓰는지. 잠금 없이도 읽는다. */
    boolean isRegistrationNumberUsed(UUID artistId, UUID exceptMusicId, RegistrationNumber number) {
        return jdbc.sql("""
                        SELECT 1 FROM music
                        WHERE artist_id = :artistId AND registration_number = :number AND deleted_at IS NULL
                            AND id <> :musicId
                        """)
                .param("artistId", artistId)
                .param("number", number.value())
                .param("musicId", exceptMusicId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** AI가 입력을 거절해 거절 기간 안에 지운 이 아티스트의 곡에서, 거절한 파일이 이 파일인지 */
    boolean isRejectedUpload(MusicTransactions.LockedMusicArtist artist, Sha256 sha256, Duration period) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM music_audio_revisions r
                            -- 거절한 revision은 삭제하며 올린 번호의 바로 앞이다
                            JOIN music m ON m.id = r.music_id AND r.audio_revision = m.audio_revision - 1
                            WHERE r.artist_id = :artistId AND r.sha256 = :sha256 AND r.processing_status = 'FAILED'
                                AND m.deleted_reason = 'AI_INPUT_REJECTED'
                                AND m.deleted_at > now() - CAST(:period AS interval))
                        """)
                .param("artistId", artist.getArtistId())
                .param("sha256", bytes(sha256))
                .param("period", period.toMillis() + " milliseconds")
                .query(Boolean.class)
                .single();
    }

    /** 곡의 아티스트. 어느 아티스트의 잠금을 잡을지 정하려고 잠금 없이 읽는다. 바뀌지 않는 값이다. */
    Optional<UUID> findArtistId(UUID musicId) {
        return jdbc.sql("SELECT artist_id FROM music WHERE id = :musicId")
                .param("musicId", musicId)
                .query(UUID.class)
                .optional();
    }

    /** 처리 중인 revision만 FAILED로 바꾼다. 바꿨으면 true다. */
    boolean markRevisionFailed(MusicTransactions.LockedMusicArtist artist, UUID musicId, long audioRevision) {
        return jdbc.sql("""
                        UPDATE music_audio_revisions SET processing_status = 'FAILED'
                        WHERE music_id = :musicId AND artist_id = :artistId AND audio_revision = :revision
                            AND processing_status = 'PROCESSING'
                        """)
                        .param("musicId", musicId)
                        .param("artistId", artist.getArtistId())
                        .param("revision", audioRevision)
                        .update()
                == 1;
    }

    /** AI 입력 거절을 처리할 때 곡을 지울지 가르는 값 */
    RejectedSong findRejectedSong(MusicTransactions.LockedMusicArtist artist, UUID musicId, long audioRevision) {
        return jdbc.sql("""
                        SELECT m.deleted_at IS NOT NULL AS is_deleted, m.suspended_at IS NOT NULL AS is_suspended,
                            m.rights_basis, m.audio_revision,
                            EXISTS (SELECT 1 FROM music_audio_revisions r
                                    WHERE r.music_id = m.id AND r.processing_status = 'ACTIVE') AS has_active,
                            (SELECT r.duration_micros FROM music_audio_revisions r
                                    WHERE r.music_id = m.id AND r.audio_revision = :audioRevision) AS rejected_duration_micros
                        FROM music m WHERE m.id = :musicId AND m.artist_id = :artistId
                        """)
                .param("musicId", musicId)
                .param("artistId", artist.getArtistId())
                .param("audioRevision", audioRevision)
                .query((rs, rowNum) -> new RejectedSong(
                        rs.getBoolean("is_deleted"),
                        rs.getBoolean("is_suspended"),
                        RightsBasis.valueOf(rs.getString("rights_basis")),
                        rs.getBoolean("has_active"),
                        rs.getLong("audio_revision"),
                        Duration.of(rs.getLong("rejected_duration_micros"), ChronoUnit.MICROS)))
                .single();
    }

    /** AI 입력 거절로 곡을 삭제한다. 삭제로 올린 revision 번호에는 revision 행을 만들지 않는다. */
    void deleteForRejectedInput(MusicTransactions.LockedMusicArtist artist, UUID musicId) {
        jdbc.sql("""
                        UPDATE music
                        SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED', audio_revision = audio_revision + 1
                        WHERE id = :musicId AND artist_id = :artistId
                        """)
                .param("musicId", musicId)
                .param("artistId", artist.getArtistId())
                .update();
    }

    /** 아티스트가 자기 곡을 지운다. 삭제하지 않았고 중단되지 않은 곡만 지우며, 지웠으면 true다(ADR music_upload/09 §4). */
    boolean deleteByArtist(MusicTransactions.LockedMusicArtist artist, UUID musicId) {
        return jdbc.sql("""
                        UPDATE music
                        SET deleted_at = now(), deleted_reason = 'ARTIST_DELETED', audio_revision = audio_revision + 1
                        WHERE id = :musicId AND artist_id = :artistId AND deleted_at IS NULL AND suspended_at IS NULL
                        """)
                        .param("musicId", musicId)
                        .param("artistId", artist.getArtistId())
                        .update()
                == 1;
    }

    /** 이 아티스트의 삭제하지 않은 곡이 권리 중단됐는지. 곡이 없으면 비어 있다. 삭제가 0행일 때 응답 코드만 가른다. */
    Optional<Boolean> isLiveSongSuspended(MusicTransactions.LockedMusicArtist artist, UUID musicId) {
        return jdbc.sql("""
                        SELECT suspended_at IS NOT NULL FROM music
                        WHERE id = :musicId AND artist_id = :artistId AND deleted_at IS NULL
                        """)
                .param("musicId", musicId)
                .param("artistId", artist.getArtistId())
                .query(Boolean.class)
                .optional();
    }

    /** 그 revision의 원본 객체 키. 없는 revision이면 비어 있다. */
    Optional<ObjectKey> findAudioKey(UUID musicId, long audioRevision) {
        return jdbc.sql("""
                        SELECT object_key FROM music_audio_revisions
                        WHERE music_id = :musicId AND audio_revision = :audioRevision
                        """)
                .param("musicId", musicId)
                .param("audioRevision", audioRevision)
                .query(String.class)
                .optional()
                .map(ObjectKey::stored);
    }

    /** 그 곡의 지금 등록증 객체 키 */
    Optional<ObjectKey> findCertificateKey(MusicTransactions.LockedMusicArtist artist, UUID musicId) {
        return jdbc.sql("""
                        SELECT registration_certificate_key FROM music
                        WHERE id = :musicId AND artist_id = :artistId AND registration_certificate_key IS NOT NULL
                        """)
                .param("musicId", musicId)
                .param("artistId", artist.getArtistId())
                .query(String.class)
                .optional()
                .map(ObjectKey::stored);
    }

    /** 그 곡이 가리키는 객체 키 전부: 모든 revision의 원본, 이용허락서, 등록증 */
    List<ObjectKey> findObjectKeys(MusicTransactions.LockedMusicArtist artist, UUID musicId) {
        return jdbc
                .sql("""
                        SELECT object_key FROM music_audio_revisions WHERE music_id = :musicId AND artist_id = :artistId
                        UNION ALL
                        SELECT object_key FROM music_rights_licenses WHERE music_id = :musicId AND artist_id = :artistId
                        UNION ALL
                        SELECT registration_certificate_key FROM music
                        WHERE id = :musicId AND artist_id = :artistId AND registration_certificate_key IS NOT NULL
                        """)
                .param("musicId", musicId)
                .param("artistId", artist.getArtistId())
                .query(String.class)
                .list()
                .stream()
                .map(ObjectKey::stored)
                .toList();
    }

    /**
     * 곡마다 지울 객체 키: 모든 revision의 원본, 이용허락서, 등록증(ADR music_upload/09 §5 3). 서류 보존 곡은 원본만 고른다. 키가 없는
     * 곡은 빠진다.
     */
    Map<UUID, List<ObjectKey>> findObjectKeys(Collection<UUID> musicIds) {
        Map<UUID, List<ObjectKey>> keys = new HashMap<>();
        jdbc.sql("""
                        SELECT r.music_id, r.object_key FROM music_audio_revisions r WHERE r.music_id IN (:ids)
                        UNION ALL
                        SELECT l.music_id, l.object_key FROM music_rights_licenses l JOIN music m ON m.id = l.music_id
                        WHERE l.music_id IN (:ids) AND NOT m.objects_retain_documents
                        UNION ALL
                        SELECT m.id, m.registration_certificate_key FROM music m
                        WHERE m.id IN (:ids) AND m.registration_certificate_key IS NOT NULL
                            AND NOT m.objects_retain_documents
                        """)
                .param("ids", musicIds)
                .query((rs, rowNum) -> Map.entry(rs.getObject(1, UUID.class), ObjectKey.stored(rs.getString(2))))
                .list()
                .forEach(row -> keys.computeIfAbsent(row.getKey(), id -> new ArrayList<>()).add(row.getValue()));
        return keys;
    }

    /** 아티스트마다 등록정보 일치가 남은 곡의 등록부. 중단하거나 삭제한 곡은 뺀다. 한 번의 조회로 읽는다. */
    List<MatchedRegistry> findMatchedRegistries(Collection<UUID> artistIds) {
        return jdbc.sql("""
                        SELECT DISTINCT artist_id, registration_registry FROM music
                        WHERE artist_id IN (:artistIds) AND registration_number IS NOT NULL
                            AND suspended_at IS NULL AND deleted_at IS NULL
                        """)
                .param("artistIds", artistIds)
                .query((rs, rowNum) -> new MatchedRegistry(
                        rs.getObject("artist_id", UUID.class),
                        RegistrySource.valueOf(rs.getString("registration_registry"))))
                .list();
    }

    void recordRegistration(MusicTransactions.LockedMusicArtist artist, Registration registration) {
        jdbc.sql("""
                        UPDATE music
                        SET registration_number = :number, registration_matched_at = :matchedAt,
                            registration_identity_verification_id = :verificationId,
                            registration_certificate_key = :certificateKey, registration_registry = :registry
                        WHERE id = :musicId AND artist_id = :artistId
                        """)
                .param("number", registration.number().value())
                .param("matchedAt", registration.matchedAt().atOffset(ZoneOffset.UTC))
                .param("verificationId", registration.identityVerificationId())
                .param("certificateKey", registration.certificateKey().getValue())
                .param("registry", registration.source().name())
                .param("musicId", registration.musicId())
                .param("artistId", artist.getArtistId())
                .update();
    }

    private static MusicView view(ResultSet rs) throws SQLException {
        return new MusicView(
                rs.getObject("id", UUID.class),
                rs.getString("title"),
                rs.getObject("is_cover", Boolean.class),
                rs.getObject("is_own_composition", Boolean.class),
                rs.getObject("has_third_party_rights", Boolean.class),
                rs.getObject("is_collectively_managed", Boolean.class),
                new MusicView.Rights(
                        RightsBasis.valueOf(rs.getString("rights_basis")),
                        rs.getBoolean("is_registration_matched"),
                        rs.getString("registration_registry"),
                        rs.getBoolean("is_suspended")),
                MusicView.AudioStatus.valueOf(rs.getString("processing_status")),
                MusicView.timestamp(
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()));
    }

    private LiveUpload liveUpload(ResultSet rs) throws SQLException {
        MusicView view = view(rs);
        // 신고가 없는 곡(DEMO_SEED)은 동의 버전이 비어 있어 어떤 요청과도 같지 않다
        RightsDeclaration rights = new RightsDeclaration(
                rs.getBoolean("is_cover"),
                rs.getBoolean("is_own_composition"),
                rs.getBoolean("has_third_party_rights"),
                rs.getBoolean("is_collectively_managed"),
                rs.getString("rights_warranty_version"));
        UploadFingerprint fingerprint =
                new UploadFingerprint(new MusicTitle(view.title()), rights, licenseHashes(view.musicId()));
        return new LiveUpload(new ExistingUpload(view.musicId(), fingerprint), view);
    }

    private List<Sha256> licenseHashes(UUID musicId) {
        return jdbc.sql("SELECT encode(sha256, 'hex') FROM music_rights_licenses WHERE music_id = :musicId")
                .param("musicId", musicId)
                .query((rs, rowNum) -> new Sha256(rs.getString(1)))
                .list();
    }

    int countLiveSongs(MusicTransactions.LockedMusicArtist artist) {
        return jdbc.sql("SELECT count(*) FROM music WHERE artist_id = :artistId AND deleted_at IS NULL")
                .param("artistId", artist.getArtistId())
                .query(Integer.class)
                .single();
    }

    /** AI 등록이 끝난 revision을 추천 후보로 바꾼다. 처리 중인 최신 revision이고 곡이 남아 있을 때만 바뀐다. */
    boolean activateRevision(MusicTransactions.LockedMusicArtist artist, RevisionRef ref) {
        return finishProcessing(artist, ref, "ACTIVE");
    }

    boolean failRevision(MusicTransactions.LockedMusicArtist artist, RevisionRef ref) {
        return finishProcessing(artist, ref, "FAILED");
    }

    private boolean finishProcessing(MusicTransactions.LockedMusicArtist artist, RevisionRef ref, String status) {
        return jdbc.sql("""
                UPDATE music_audio_revisions r
                SET processing_status = :status
                FROM music m
                WHERE m.id = r.music_id AND m.artist_id = :artistId AND m.deleted_at IS NULL
                    AND m.audio_revision = r.audio_revision
                    AND r.music_id = :musicId AND r.audio_revision = :audioRevision
                    AND r.processing_status = 'PROCESSING'
                """)
                        .param("status", status)
                        .param("artistId", artist.getArtistId())
                        .param("musicId", ref.musicId())
                        .param("audioRevision", ref.audioRevision())
                        .update()
                == 1;
    }

    /** 같은 아티스트가 같은 파일로 만든 곡이 이미 있어 넣지 못했는지. 오류 메시지가 아니라 제약 이름으로 가른다. */
    static boolean isSameFileConflict(DuplicateKeyException e) {
        return violates(e, SAME_FILE_UNIQUE_INDEX);
    }

    /** 같은 아티스트의 다른 곡이 이미 그 등록번호를 써서 남기지 못했는지 */
    static boolean isRegistrationNumberConflict(DuplicateKeyException e) {
        return violates(e, REGISTRATION_NUMBER_UNIQUE_INDEX);
    }

    private static boolean violates(DuplicateKeyException e, String constraint) {
        return Stream.iterate((Throwable) e, Objects::nonNull, Throwable::getCause)
                .anyMatch(cause -> cause instanceof PSQLException postgres
                        && postgres.getServerErrorMessage() != null
                        && constraint.equals(postgres.getServerErrorMessage().getConstraint()));
    }

    /** 곡 하나와 그 음원의 첫 revision을 넣는다. */
    void insertUpload(MusicTransactions.LockedMusicArtist artist, NewSong song) {
        jdbc.sql("""
                        INSERT INTO music (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                            is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                            upload_sha256, audio_revision, created_at)
                        VALUES (:id, :artistId, :title, :isCover, :isOwnComposition, :hasThirdPartyRights,
                            :isCollectivelyManaged, :basis, :warrantyVersion, :createdAt, :sha256, 1, :createdAt)
                        """)
                .param("id", song.musicId())
                .param("artistId", artist.getArtistId())
                .param("title", song.title().value())
                .param("isCover", song.rights().isCover())
                .param("isOwnComposition", song.rights().isOwnComposition())
                .param("hasThirdPartyRights", song.rights().hasThirdPartyRights())
                .param("isCollectivelyManaged", song.rights().isCollectivelyManaged())
                .param("basis", RightsBasis.DECLARED.name())
                .param("warrantyVersion", song.rights().rightsWarrantyVersion())
                .param("createdAt", song.createdAt().atOffset(ZoneOffset.UTC))
                .param("sha256", bytes(song.sha256()))
                .update();
        jdbc.sql("""
                        INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key, audio_format,
                            size_bytes, sha256, duration_micros, processing_status, created_at)
                        VALUES (:musicId, :artistId, 1, :objectKey, :format, :size, :sha256, :duration, :status, :createdAt)
                        """)
                .param("musicId", song.musicId())
                .param("artistId", artist.getArtistId())
                .param("objectKey", song.audioKey().getValue())
                .param("format", song.audio().format().name())
                .param("size", song.audioSize())
                .param("sha256", bytes(song.sha256()))
                .param("duration", song.audio().durationMicros())
                .param("status", MusicView.AudioStatus.PROCESSING.name())
                .param("createdAt", song.createdAt().atOffset(ZoneOffset.UTC))
                .update();
        for (NewLicense license : song.licenses()) {
            jdbc.sql("""
                            INSERT INTO music_rights_licenses (id, music_id, artist_id, object_key, format, size_bytes,
                                sha256, created_at)
                            VALUES (:id, :musicId, :artistId, :objectKey, :format, :size, :sha256, :createdAt)
                            """)
                    .param("id", license.id())
                    .param("musicId", song.musicId())
                    .param("artistId", artist.getArtistId())
                    .param("objectKey", license.key().getValue())
                    .param("format", license.content().format().name())
                    .param("size", license.content().file().size())
                    .param("sha256", bytes(license.content().sha256()))
                    .param("createdAt", song.createdAt().atOffset(ZoneOffset.UTC))
                    .update();
        }
    }

    private static byte[] bytes(Sha256 sha256) {
        return HexFormat.of().parseHex(sha256.hex());
    }

    /** 이미 있는 곡. 같은 요청인지 비교할 값과 응답을 함께 든다. */
    record LiveUpload(ExistingUpload upload, MusicView view) {}

    /** 새로 올리는 곡 */
    record NewSong(
            UUID musicId,
            MusicTitle title,
            RightsDeclaration rights,
            ObjectKey audioKey,
            AudioFacts audio,
            long audioSize,
            Sha256 sha256,
            Instant createdAt,
            List<NewLicense> licenses) {}

    /** 호출자의 삭제하지 않은 곡 */
    record OwnSong(MusicView view) {}

    record RejectedSong(
            boolean isDeleted,
            boolean isSuspended,
            RightsBasis basis,
            boolean hasActiveRevision,
            long latestRevision,
            Duration rejectedDuration) {}

    /** 대조를 통과한 곡에 남기는 등록 칸 다섯 */
    record Registration(
            UUID musicId,
            RegistrationNumber number,
            Instant matchedAt,
            UUID identityVerificationId,
            ObjectKey certificateKey,
            RegistrySource source) {}

    /** 아티스트와, 그 아티스트의 곡이 일치한 등록부 하나 */
    record MatchedRegistry(UUID artistId, RegistrySource source) {}

    /** 곡과 함께 올리는 이용허락서 하나 */
    record NewLicense(UUID id, ObjectKey key, ContentVerdict.License content) {}
}
