package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** 서버에 조립한 AI 등록 배경 작업(ADR music_upload/06 §2·§6·§12). AI는 로컬 HTTP 대역이다. */
@Import(AudioRegistrationWiringIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu63-test",
            "music.ai-registration.enabled=true",
            "music.ai-registration.notify-active.enabled=true",
            "music.ai-registration.tick=100ms"
        })
// 캐시에 남은 context의 tick이 계속 돌지 않게 닫는다
@DirtiesContext
class AudioRegistrationWiringIntegrationTest extends EventIntegrationTestBase {

    private static final FakeAudioAi AI = new FakeAudioAi();

    @TestConfiguration(proxyBeanMethods = false)
    static class StoreDouble {
        @Bean
        @Primary
        RecordingObjectStore recordingObjectStore() {
            return new RecordingObjectStore();
        }
    }

    @DynamicPropertySource
    static void aiAddress(DynamicPropertyRegistry registry) {
        registry.add("music.ai-registration.base-url", AI::baseUrl);
    }

    @AfterAll
    static void stopAi() {
        AI.close();
    }

    @Test
    void 켜면_tick이_스스로_돌아_ACTIVE를_통지하고_동의하지_않은_아티스트의_PROCESSING_곡은_아무도_점유하지_않는다() {
        UUID artistId =
                newUser(UserRole.ARTIST, "registration-wiring@example.com").getId();
        UUID processing = RegistrationFixtures.processingSong(jdbcTemplate, artistId);
        UUID active = RegistrationFixtures.processingSong(jdbcTemplate, artistId);
        AI.answer(204, "");
        jdbcTemplate.update("UPDATE music_audio_revisions SET processing_status = 'ACTIVE' WHERE music_id = ?", active);
        jdbcTemplate.update("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    generation_profile_sha256, created_at, updated_at)
                VALUES (?, 1, 0, now(), decode(repeat('cd', 32), 'hex'), now(), now())
                """, active);

        await().atMost(Duration.ofSeconds(10))
                .until(() -> jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM music_audio_registrations WHERE active_notified_at IS NOT NULL",
                                Integer.class)
                        == 1);

        assertThat(AI.requests)
                .singleElement()
                .satisfies(request -> assertThat(request.uri().getPath())
                        .isEqualTo("/internal/v1/audio-embeddings/" + active + "/active"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM music_audio_registrations WHERE music_id = ?", Integer.class, processing))
                .isZero();
    }
}
