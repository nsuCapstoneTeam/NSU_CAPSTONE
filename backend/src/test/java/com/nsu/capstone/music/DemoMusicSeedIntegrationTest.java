package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** 시연 시드가 곡을 만들지 않는 경우(ADR music_upload/04 §9). 저장소는 대역이고, 시드 jar 실행은 {@link DemoMusicSeedJarIntegrationTest}가 본다. */
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(properties = {"music.storage.enabled=true", "music.storage.bucket=nsu89-test"})
class DemoMusicSeedIntegrationTest extends EventIntegrationTestBase {

    @TempDir
    private Path directory;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private RecordingObjectStore store;

    private User artist;

    @BeforeEach
    void seededArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "seed-rejection@example.com");
    }

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
    }

    @Test
    void 살아_있는_곡이_셋이면_만들지_않는다() throws Exception {
        assertThat(seed("mpeg1-stereo-60s")).isZero();
        assertThat(seed("mpeg1-mono-60s")).isZero();
        assertThat(seed("mpeg2-stereo-60s")).isZero();
        store.reset();

        int exitCode = seed("mpeg2-mono-60s");

        assertRejected(exitCode, 3, 3);
    }

    @Test
    void 길이가_범위를_벗어난_MP3는_만들지_않는다() throws Exception {
        assertRejected(seed("mpeg1-stereo-over-60s"), 3, 0);
    }

    @Test
    void MP3가_아닌_파일은_만들지_않는다() throws Exception {
        int exitCode = seed(artist.getEmail(), "시연용 곡", audioFile("%PDF-1.7".getBytes(StandardCharsets.US_ASCII)));

        assertRejected(exitCode, 3, 0);
    }

    @Test
    void 아티스트_계정이_아닌_이메일은_만들지_않는다() throws Exception {
        User partner = newUser(UserRole.EVENT_PARTNER, "seed-partner@example.com");

        int exitCode = seed(partner.getEmail(), "시연용 곡", audioFile(lameMp3("mpeg1-stereo-60s")));

        assertRejected(exitCode, 3, 0);
    }

    @Test
    void 곡_제목이_비면_입력_오류다() throws Exception {
        int exitCode = seed(artist.getEmail(), "  ", audioFile(lameMp3("mpeg1-stereo-60s")));

        assertRejected(exitCode, 2, 0);
    }

    @Test
    void MP3_경로에_파일이_없으면_입력_오류다() {
        assertRejected(seed(artist.getEmail(), "시연용 곡", directory.resolve("없는-파일.mp3")), 2, 0);
    }

    private int seed(String fixture) throws IOException {
        return seed(artist.getEmail(), "시연용 곡", audioFile(lameMp3(fixture)));
    }

    private int seed(String email, String title, Path audio) {
        return DemoMusicSeed.create(context, email, title, audio);
    }

    private Path audioFile(byte[] content) throws IOException {
        return Files.write(Files.createTempFile(directory, "seed", ".mp3"), content);
    }

    private void assertRejected(int exitCode, int expected, int songs) {
        assertThat(exitCode).isEqualTo(expected);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM music", Integer.class))
                .isEqualTo(songs);
        assertThat(store.puts).isEmpty();
    }
}
