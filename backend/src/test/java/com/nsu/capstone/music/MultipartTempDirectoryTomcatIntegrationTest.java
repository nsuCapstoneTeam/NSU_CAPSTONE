package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 임시 디렉터리에 문제가 있으면 입력 오류(400)가 아니라 서버 오류(500)다(ADR music_upload/04 §7.4). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MultipartFormPartsTomcatIntegrationTest.ProbeController.class)
class MultipartTempDirectoryTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final Path LOCATION =
            Path.of(System.getProperty("java.io.tmpdir"), "nsu89-multipart-" + UUID.randomUUID());

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    @DynamicPropertySource
    static void multipartLocation(DynamicPropertyRegistry registry) {
        registry.add("spring.servlet.multipart.location", LOCATION::toString);
    }

    @AfterEach
    void removeLocation() throws IOException {
        if (Files.exists(LOCATION)) {
            Files.setPosixFilePermissions(LOCATION, PosixFilePermissions.fromString("rwx------"));
            Files.delete(LOCATION);
        }
    }

    @Test
    void 임시_디렉터리가_없고_만들_수_없으면_500이고_메시지_없는_ERROR_한_줄이다() throws Exception {
        // 없기만 하면 Boot가 Tomcat에 만들게 하므로, 같은 이름의 파일을 두어 만들지 못하게 한다
        Files.createFile(LOCATION);

        assertServerError();
    }

    @Test
    void 임시_디렉터리에_쓰지_못하면_500이고_메시지_없는_ERROR_한_줄이다() throws Exception {
        Files.createDirectories(LOCATION);
        Files.setPosixFilePermissions(LOCATION, PosixFilePermissions.fromString("r-x------"));

        assertServerError();
    }

    private void assertServerError() throws IOException, InterruptedException {
        User artist = newUser(UserRole.ARTIST, "multipart-disk@example.com");
        String email = "multipart-disk-probe@example.com";
        var body = new MultipartFormPartsTomcatIntegrationTest.Body()
                .file("file", email + ".mp3", "audio/mpeg", "data".getBytes(UTF_8));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + MultipartFormPartsTomcatIntegrationTest.PROBE))
                .header("Authorization", bearer(artist))
                .header(
                        "Content-Type",
                        "multipart/form-data; boundary=" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.bytes()))
                .build();

        try (LogCapture capture = LogCapture.start(environment);
                HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.ofString())
                            .statusCode())
                    .isEqualTo(500);
            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"level\":\"ERROR\""))
                    .hasSize(1);
            assertThat(capture.lines())
                    .noneMatch(line -> line.contains(email)
                            || line.contains(LOCATION.getFileName().toString()));
        }
    }
}
