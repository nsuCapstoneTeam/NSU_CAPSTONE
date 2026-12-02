package com.nsu.capstone.music;

import com.nsu.capstone.music.domain.RightsBasis;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 곡 표의 SQL은 여기에만 둔다. 쓰기는 아티스트의 곡 쓰기 잠금을 잡은 증표를 받는다. */
@RequiredArgsConstructor
class MusicTable {

    private final JdbcClient jdbc;

    /** 잠금 없이 읽는다. 쓰기 트랜잭션은 계정 행을 잠그고 다시 확인한다. */
    boolean isActiveArtist(UUID userId) {
        return jdbc.sql("SELECT 1 FROM users WHERE id = :id AND role = 'ARTIST' AND status = 'ACTIVE'")
                .param("id", userId)
                .query(Integer.class)
                .optional()
                .isPresent();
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

    /** 곡과 함께 올리는 이용허락서 하나 */
    record NewLicense(UUID id, ObjectKey key, ContentVerdict.License content) {}
}
