package com.nsu.capstone.artist.airecommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.application.EligibilityFilter;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/** AI_RECOMMENDATION_ENABLED 판정(API 13 §6)의 진리표와 Eligibility 저작권 조건과의 대조. */
class AiRecommendationEligibilityIntegrationTest extends AiRecommendationIntegrationTestBase {

    private static final Logger log = LoggerFactory.getLogger(AiRecommendationEligibilityIntegrationTest.class);

    private enum Account {
        ACTIVE,
        SUSPENDED,
        WITHDRAWN
    }

    private enum Consent {
        NONE,
        OPEN,
        CLOSED
    }

    private enum Song {
        DECLARED,
        VERIFIED,
        DEMO_SEED,
        SUSPENDED,
        DELETED
    }

    @Autowired
    EligibilityFilter eligibilityFilter;

    private int artists;

    @AfterEach
    void deleteSongs() {
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
    }

    @Test
    void aDeclaredSongWhoseAudioIsStillProcessingMakesTheArtistRecommendable() throws Exception {
        insertSong(artist, RightsBasis.DECLARED);

        turnOn(artist, "v1", 0).andExpect(status().isOk()).andExpect(content().json("""
                {"isTurnedOn": true, "isRecommendationEnabled": true, "notRecommendableReasons": []}
                """));
    }

    @Test
    void theViewsFollowTheTruthTable() {
        SoftAssertions.assertSoftly(softly -> {
            for (Account account : Account.values()) {
                for (Consent consent : Consent.values()) {
                    for (Song song : Song.values()) {
                        User user = artistWith(account, consent, song);
                        boolean active = account == Account.ACTIVE;
                        boolean turnedOn = consent == Consent.OPEN;
                        boolean usable = song == Song.DECLARED || song == Song.VERIFIED;

                        softly.assertThat(judgement(user))
                                .as("%s, 동의 %s, 곡 %s", account, consent, song)
                                .containsEntry("is_account_active", active)
                                .containsEntry("is_turned_on", turnedOn)
                                .containsEntry("has_recommendable_music", usable)
                                .containsEntry("is_enabled", active && turnedOn && usable);
                    }
                }
            }
        });
    }

    /** 뷰의 곡 조건과 EligibilityFilter의 저작권 조건은 같은 곡을 통과시킨다. */
    @Test
    void theViewAcceptsTheSameSongsAsTheCopyrightCondition() {
        assertThat(RightsBasis.values())
                .as("권리 근거 값이 늘면 판정 뷰의 곡 조건을 함께 정한다")
                .containsExactly(RightsBasis.DECLARED, RightsBasis.VERIFIED, RightsBasis.DEMO_SEED);
        for (RightsBasis basis : RightsBasis.values()) {
            for (boolean suspended : new boolean[] {false, true}) {
                User user = newArtist();
                UUID musicId = insertSong(user, basis);
                if (suspended) {
                    jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", musicId);
                }
                MusicCandidate candidate = new MusicCandidate(musicId, 1, user.getId(), basis, suspended);

                assertThat(judgement(user).get("has_recommendable_music"))
                        .as("%s, 중단 %s", basis, suspended)
                        .isEqualTo(!eligibilityFilter
                                .filterAccountAndCopyright(List.of(candidate))
                                .isEmpty());
            }
        }
    }

    /** ADR ai_recommendation_optin/00 Consequences: 후보 조회의 실행 계획을 시험 로그에 남긴다. */
    @Test
    void listsTheEnabledArtistsAmongManyAndLeavesThePlanInTheLog() {
        for (int i = 0; i < 200; i++) {
            User user = newArtist();
            insertSong(user, RightsBasis.DECLARED);
            if (i % 2 == 0) {
                insertOpenConsent(user, "v1", NOW);
            }
        }
        jdbcTemplate.execute("ANALYZE users, music, ai_analysis_consents");

        List<String> plan = jdbcTemplate.queryForList(
                "EXPLAIN (ANALYZE, BUFFERS) SELECT artist_id FROM ai_recommendation_enabled_artists", String.class);

        log.info("AI 추천 후보 아티스트 조회의 실행 계획:\n{}", String.join("\n", plan));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM ai_recommendation_enabled_artists", Long.class))
                .isEqualTo(100);
    }

    private User artistWith(Account account, Consent consent, Song song) {
        User user = newArtist();
        UUID musicId = insertSong(user, rightsBasisOf(song));
        if (song == Song.SUSPENDED) {
            jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", musicId);
        }
        if (song == Song.DELETED) {
            jdbcTemplate.update(
                    "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", musicId);
        }
        // 새 동의는 ACTIVE 계정에만 생기므로 동의를 먼저 만들고 계정 상태를 바꾼다
        if (consent != Consent.NONE) {
            insertOpenConsent(user, "v1", NOW);
        }
        if (consent == Consent.CLOSED) {
            jdbcTemplate.update(
                    "UPDATE ai_analysis_consents SET ended_at = consented_at, end_reason = 'WITHDRAWN' WHERE artist_id = ?",
                    user.getId());
        }
        changeStatus(user, account.name());
        return user;
    }

    private static RightsBasis rightsBasisOf(Song song) {
        return switch (song) {
            case DECLARED, SUSPENDED, DELETED -> RightsBasis.DECLARED;
            case VERIFIED -> RightsBasis.VERIFIED;
            case DEMO_SEED -> RightsBasis.DEMO_SEED;
        };
    }

    private User newArtist() {
        return newUser(UserRole.ARTIST, "judged-%d@example.com".formatted(artists++));
    }

    private Map<String, Object> judgement(User user) {
        return jdbcTemplate.queryForMap("""
                SELECT is_account_active, is_turned_on, has_recommendable_music,
                       artist_id IN (SELECT artist_id FROM ai_recommendation_enabled_artists) AS is_enabled
                FROM ai_recommendation_status WHERE artist_id = ?
                """, user.getId());
    }
}
