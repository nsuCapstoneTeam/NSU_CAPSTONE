package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 업로드가 컨트롤러에 닿기 전에는 어느 필터도 본문을 파싱하지 않는다(ADR music_upload/04 §13 "필터 전제"). Tomcat은 파트마다 임시 파일을
 * 만들므로, 필터 사슬의 끝에서 임시 파일을 센다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({MusicUploadIntegrationTest.StoreDouble.class, MusicUploadFilterPremiseTomcatIntegrationTest.Probe.class})
@TestPropertySource(properties = {"music.storage.enabled=true", "music.storage.bucket=nsu89-test"})
class MusicUploadFilterPremiseTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final Path LOCATION = createLocation();

    private static final String PARSE_EARLY = "X-Test-Parse-Early";

    @LocalServerPort
    int port;

    @Autowired
    private TempFileProbe probe;

    @DynamicPropertySource
    static void multipartLocation(DynamicPropertyRegistry registry) {
        registry.add("spring.servlet.multipart.location", LOCATION::toString);
    }

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 업로드가_필터_사슬을_지날_때까지_임시_파일이_없다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "filter-premise@example.com");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());

        assertThat(upload(artist, lameMp3("mpeg1-stereo-60s"), false).statusCode())
                .isEqualTo(201);
        assertThat(probe.filesAtEndOfChain.get()).isZero();

        // 대조: 필터가 파라미터를 읽으면 파싱이 일어나고, 이 관찰이 그것을 잡는다
        upload(artist, lameMp3("mpeg1-mono-60s"), true);
        assertThat(probe.filesAtEndOfChain.get()).isPositive();
    }

    private HttpResponse<String> upload(User caller, byte[] audio, boolean parseEarly)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/me/music"))
                .header("Authorization", bearer(caller))
                .header(
                        "Content-Type",
                        "multipart/form-data; boundary=" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(validUpload(audio).bytes()));
        if (parseEarly) {
            request.header(PARSE_EARLY, "true");
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static Path createLocation() {
        try {
            return Files.createTempDirectory("nsu89-filter-premise-");
        } catch (IOException e) {
            throw new UncheckedIOException("임시 디렉터리를 만들지 못했다", e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Probe {

        @Bean
        TempFileProbe tempFileProbe() {
            return new TempFileProbe();
        }

        @Bean
        FilterRegistrationBean<TempFileProbe> tempFileProbeRegistration(TempFileProbe probe) {
            FilterRegistrationBean<TempFileProbe> registration = new FilterRegistrationBean<>(probe);
            registration.setOrder(Ordered.LOWEST_PRECEDENCE);
            return registration;
        }
    }

    static class TempFileProbe extends OncePerRequestFilter {

        final AtomicLong filesAtEndOfChain = new AtomicLong(-1);

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (request.getHeader(PARSE_EARLY) != null) {
                request.getParameter("title");
            }
            try (Stream<Path> files = Files.list(LOCATION)) {
                filesAtEndOfChain.set(files.count());
            }
            chain.doFilter(request, response);
        }
    }
}
