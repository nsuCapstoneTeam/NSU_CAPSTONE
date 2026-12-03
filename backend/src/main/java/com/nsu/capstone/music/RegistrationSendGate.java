package com.nsu.capstone.music;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/** AI로 보내기 전 확인(ADR music_upload/06 §6). 자격 조각은 점유와 stuck 문장도 함께 쓴다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RegistrationSendGate {

    /** NSU-201의 공개 뷰가 없는 동안은 아무도 켜지 않은 것으로 본다. 나중에 머지되는 쪽이 뷰 조회로 바꾼다. */
    private static final String ENABLED_ARTISTS = "SELECT NULL::uuid WHERE FALSE";

    private final JdbcClient jdbc;

    /** 동의한 아티스트를 고르는 조각. 두 인자 생성자로 바꾸는 것은 시험뿐이다. */
    private final String enabledArtists;

    RegistrationSendGate(JdbcClient jdbc) {
        this(jdbc, ENABLED_ARTISTS);
    }

    /** {@code music m}과 {@code music_audio_revisions r}를 함께 읽는 문장에 붙이는 자격 조건 */
    String eligibleSql() {
        return """
                m.deleted_at IS NULL AND m.suspended_at IS NULL AND m.rights_basis IN ('DECLARED', 'VERIFIED')
                AND r.audio_revision = m.audio_revision AND r.processing_status = 'PROCESSING'
                AND NOT EXISTS (SELECT 1 FROM music_audio_revisions a
                    WHERE a.music_id = m.id AND a.processing_status = 'ACTIVE')
                AND m.artist_id IN (%s)
                """.formatted(enabledArtists);
    }
}
