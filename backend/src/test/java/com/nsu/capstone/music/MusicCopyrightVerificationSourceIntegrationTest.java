package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.trust.profile.domain.VerificationItem;
import com.nsu.capstone.trust.profile.domain.VerificationProvider;
import com.nsu.capstone.trust.profile.domain.VerificationType;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** {@code COPYRIGHT}를 넣는 곡의 조건과 조회 횟수(API 01 §4.3, ADR music_upload/04 §13 "COPYRIGHT source"). */
@Import(StatementCountingConfiguration.class)
class MusicCopyrightVerificationSourceIntegrationTest extends EventIntegrationTestBase {

    private static final VerificationItem DEMO =
            new VerificationItem(VerificationType.COPYRIGHT, VerificationProvider.DEMO);

    private static final VerificationItem COMMISSION =
            new VerificationItem(VerificationType.COPYRIGHT, VerificationProvider.COPYRIGHT_COMMISSION);

    @Autowired
    private MusicCopyrightVerificationSource source;

    @Autowired
    private StatementLog statementLog;

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 중단하거나_삭제하지_않은_일치_곡의_등록부마다_한_항목을_한_번의_조회로_읽는다() {
        Owner both = owner("copyright-both@example.com");
        matched(both, "DEMO", "A-1", "");
        matched(both, "DEMO", "A-2", "");
        matched(both, "COPYRIGHT_COMMISSION", "A-3", "");
        Owner demoOnly = owner("copyright-demo@example.com");
        matched(demoOnly, "DEMO", "B-1", "");
        Owner none = owner("copyright-none@example.com");
        matched(none, "DEMO", "C-1", "suspended_at");
        matched(none, "COPYRIGHT_COMMISSION", "C-2", "deleted_at");
        unmatched(none);
        statementLog.clear();

        Map<UUID, List<VerificationItem>> found = source.findVerifiedByArtistIds(List.of(
                both.user().getId(), demoOnly.user().getId(), none.user().getId()));

        assertThat(statementLog.countContaining("FROM music")).isEqualTo(1);
        assertThat(found).containsOnlyKeys(both.user().getId(), demoOnly.user().getId());
        assertThat(found.get(both.user().getId())).containsExactlyInAnyOrder(DEMO, COMMISSION);
        assertThat(found.get(demoOnly.user().getId())).containsExactly(DEMO);
    }

    private Owner owner(String email) {
        User user = newUser(UserRole.ARTIST, email);
        return new Owner(
                user, IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, user.getId(), "가상작곡가"));
    }

    private UUID unmatched(Owner owner) {
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update(
                "INSERT INTO music (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,"
                        + " is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,"
                        + " upload_sha256, audio_revision, created_at) VALUES (?, ?, '봄비', false, true, false, false,"
                        + " 'DECLARED', 'music-rights-warranty:v1', now(), sha256(?::text::bytea), 1, now())",
                id,
                owner.user().getId(),
                id.toString());
        return id;
    }

    /** 등록 칸을 채운 곡. {@code mark}가 칸 이름이면 그 칸에 지금 시각을 남긴다. */
    private void matched(Owner owner, String registry, String number, String mark) {
        UUID id = unmatched(owner);
        jdbcTemplate.update(
                "UPDATE music SET registration_number = ?, registration_matched_at = now(),"
                        + " registration_identity_verification_id = ?, registration_certificate_key = ?,"
                        + " registration_registry = ? WHERE id = ?",
                number,
                owner.verificationId(),
                "private/rights-evidence/" + UUID.randomUUID(),
                registry,
                id);
        if (!mark.isEmpty()) {
            String reason = mark.equals("deleted_at") ? ", deleted_reason = 'AI_INPUT_REJECTED'" : "";
            jdbcTemplate.update("UPDATE music SET " + mark + " = now()" + reason + " WHERE id = ?", id);
        }
    }

    private record Owner(User user, UUID verificationId) {}
}
