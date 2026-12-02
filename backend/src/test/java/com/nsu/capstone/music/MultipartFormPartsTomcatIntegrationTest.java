package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.web.MultipartEndpoint;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

/** multipart 파싱은 MockMvc가 거치지 않으므로 실제 Tomcat에서 확인한다(ADR music_upload/04 §7, §13). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MultipartFormPartsTomcatIntegrationTest.ProbeController.class)
class MultipartFormPartsTomcatIntegrationTest extends EventIntegrationTestBase {

    private static final String PROBE = "/api/v1/test/form-parts";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    private User artist;

    @Test
    void multipart는_켜되_첫_파트를_읽을_때_파싱한다() {
        assertThat(environment.getProperty("spring.servlet.multipart.enabled", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("spring.servlet.multipart.resolve-lazily", Boolean.class))
                .isTrue();
    }

    @Test
    void 텍스트_파트와_파일_파트를_이름과_내용으로_읽고_쿼리_문자열은_무시한다() throws Exception {
        byte[] audio = new byte[100 * 1024];
        new Random(89).nextBytes(audio);
        Body body = new Body().text("title", "봄 노래").file("file", "내 노래.mp3", "text/html", audio);

        HttpResponse<String> response = send(PROBE + "?title=query", body);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readValue(response.body(), String[].class))
                .containsExactlyInAnyOrder("text title 봄 노래", "file file " + audio.length + " " + sha256Hex(audio));
    }

    private HttpResponse<String> send(String path, Body body) throws IOException, InterruptedException {
        if (artist == null) {
            artist = newUser(UserRole.ARTIST, "form-parts@example.com");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", bearer(artist))
                .header("Content-Type", "multipart/form-data; boundary=" + Body.BOUNDARY)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.bytes()))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 파트를 읽은 그대로 문자열로 돌려주는 업로드 매핑 */
    @RestController
    static class ProbeController {

        @MultipartEndpoint
        @PostMapping(path = PROBE, consumes = MULTIPART_FORM_DATA_VALUE)
        List<String> read(MultipartHttpServletRequest request) throws IOException {
            List<String> seen = new ArrayList<>();
            for (FormPart part : new MultipartFormParts(request).read()) {
                seen.add(describe(part));
            }
            return seen;
        }

        private static String describe(FormPart part) throws IOException {
            switch (part) {
                case FormPart.Text text -> {
                    return "text " + text.name() + " " + text.value();
                }
                case FormPart.Attachment attachment -> {
                    IncomingFile file = attachment.content();
                    String first = sha256Hex(file.content().getInputStream().readAllBytes());
                    String again = sha256Hex(file.content().getInputStream().readAllBytes());
                    return "file " + attachment.name() + " " + file.size() + " "
                            + (first.equals(again) ? first : "다시 읽으면 다름");
                }
            }
        }
    }

    private static final class Body {

        static final String BOUNDARY = "nsu89-boundary";

        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Body text(String name, String value) {
            return part("form-data; name=\"" + name + "\"", null, value.getBytes(UTF_8));
        }

        Body file(String name, String fileName, String contentType, byte[] content) {
            return part("form-data; name=\"" + name + "\"; filename=\"" + fileName + "\"", contentType, content);
        }

        Body part(String disposition, String contentType, byte[] content) {
            write("--" + BOUNDARY + "\r\nContent-Disposition: " + disposition + "\r\n");
            if (contentType != null) {
                write("Content-Type: " + contentType + "\r\n");
            }
            write("\r\n");
            out.writeBytes(content);
            write("\r\n");
            return this;
        }

        byte[] bytes() {
            ByteArrayOutputStream whole = new ByteArrayOutputStream();
            whole.writeBytes(out.toByteArray());
            whole.writeBytes(("--" + BOUNDARY + "--\r\n").getBytes(UTF_8));
            return whole.toByteArray();
        }

        private void write(String text) {
            out.writeBytes(text.getBytes(UTF_8));
        }
    }
}
