package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.logging.LogCapture;
import com.nsu.capstone.global.web.MultipartEndpoint;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import jakarta.servlet.MultipartConfigElement;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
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

    static final String PROBE = "/api/v1/test/form-parts";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final int MIB = 1024 * 1024;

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

    @Test
    void 파일은_10MiB_요청은_30MiB까지_받고_긴_한글_파일_이름도_받는다() throws Exception {
        byte[] tenMiB = new byte[10 * MIB];
        Body body = new Body()
                .file("file", "가".repeat(500) + ".mp3", "audio/mpeg", tenMiB)
                .file("licenseFiles", "a.pdf", "application/pdf", tenMiB)
                .file("licenseFiles", "b.pdf", "application/pdf", tenMiB);

        HttpResponse<String> response = send(PROBE, body);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readValue(response.body(), String[].class)).hasSize(3);
    }

    @Test
    void 파일_하나가_10MiB를_넘거나_요청이_36MiB를_넘으면_413_ProblemDetail이다() throws Exception {
        byte[] nine = new byte[9 * MIB + MIB / 2];
        Body overFile = new Body().file("file", "a.mp3", "audio/mpeg", new byte[10 * MIB + 1]);
        Body overRequest = new Body()
                .file("file", "a.mp3", "audio/mpeg", nine)
                .file("licenseFiles", "b.pdf", "application/pdf", nine)
                .file("licenseFiles", "c.pdf", "application/pdf", nine)
                .file("licenseFiles", "d.pdf", "application/pdf", nine);

        for (Body body : List.of(overFile, overRequest)) {
            HttpResponse<String> response = send(PROBE, body);

            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("application/problem+json");
        }
    }

    @Test
    void 파트_수와_파트_머리말_상한_초과는_413이_아니라_400_VALIDATION_ERROR다() throws Exception {
        Body longHeader = new Body().file("file", "a".repeat(2100), "audio/mpeg", new byte[1]);

        assertThat(send(PROBE, textParts(20)).statusCode()).isEqualTo(200);
        assertInputError(send(PROBE, textParts(21)));
        assertInputError(send(PROBE, longHeader));
    }

    @Test
    void 파일_이름에_든_가짜_이메일과_NUL은_400이고_어떤_로그_줄에도_남지_않는다() throws Exception {
        String email = "multipart-name-probe@example.com";
        Body body = new Body().file("file", email + (char) 0 + ".txt", "text/plain", "data".getBytes(UTF_8));

        try (LogCapture capture = LogCapture.start(environment)) {
            assertInputError(send(PROBE, body));
            assertThat(capture.lines()).noneMatch(line -> line.contains(email));
        }
    }

    @Test
    void 텍스트_합계_초과와_잘못_인코딩한_파일_이름은_400이고_예외_클래스_이름만_WARN으로_남는다() throws Exception {
        String email = "multipart-encoding-probe@example.com";
        byte[] half = "v".repeat(33 * 1024).getBytes(UTF_8);
        Body bigText =
                new Body().part("form-data; name=\"title\"", null, half).part("form-data; name=\"memo\"", null, half);
        Body badEncoding = new Body()
                .part("form-data; name=\"file\"; filename*=UTF-8''" + email + "%zz", "audio/mpeg", new byte[1]);

        try (LogCapture capture = LogCapture.start(environment)) {
            assertInputError(send(PROBE, bigText));
            assertInputError(send(PROBE, badEncoding));

            assertThat(capture.lines())
                    .filteredOn(line -> line.contains("\"logger_name\":\"com.nsu.capstone.global.web.MultipartParts\""))
                    .hasSize(2)
                    .allMatch(line -> line.contains("\"level\":\"WARN\"") && line.contains("Exception"));
            assertThat(capture.lines()).noneMatch(line -> line.contains(email));
        }
    }

    @Test
    void 경계가_없거나_중간에_끝난_본문은_400이고_ERROR가_남지_않는다() throws Exception {
        byte[] unfinished =
                ("--" + Body.BOUNDARY + "\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\nv").getBytes(UTF_8);

        try (LogCapture capture = LogCapture.start(environment)) {
            assertInputError(send(PROBE, "multipart/form-data", unfinished));
            assertInputError(send(PROBE, "multipart/form-data; boundary=" + Body.BOUNDARY, unfinished));
            // 알린 길이보다 적게 보내고 보내는 쪽만 닫는다. 연결에서 읽기가 실패하면 Tomcat이 자기 400 본문으로 답한다
            assertThat(sendThenHalfClose(unfinished, unfinished.length + 5000)).startsWith("HTTP/1.1 400");

            assertThat(capture.lines()).noneMatch(line -> line.contains("\"level\":\"ERROR\""));
        }
    }

    @Test
    void 텍스트_칸_하나가_4KiB를_넘으면_400_VALIDATION_ERROR다() throws Exception {
        Body atLimit = new Body()
                .part("form-data; name=\"title\"", null, "v".repeat(4096).getBytes(UTF_8));
        Body overLimit = new Body()
                .part("form-data; name=\"title\"", null, "v".repeat(4097).getBytes(UTF_8));

        assertThat(send(PROBE, atLimit).statusCode()).isEqualTo(200);
        assertInputError(send(PROBE, overLimit));
    }

    private String sendThenHalfClose(byte[] body, int declaredLength) throws IOException {
        String head = "POST " + PROBE + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: " + bearer(artist())
                + "\r\nContent-Type: multipart/form-data; boundary=" + Body.BOUNDARY
                + "\r\nContent-Length: " + declaredLength + "\r\nConnection: close\r\n\r\n";
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(head.getBytes(UTF_8));
            socket.getOutputStream().write(body);
            socket.getOutputStream().flush();
            socket.shutdownOutput();
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }

    private static Body textParts(int count) {
        Body body = new Body();
        for (int i = 0; i < count; i++) {
            body.text("name" + i, "v");
        }
        return body;
    }

    private static void assertInputError(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("VALIDATION_ERROR");
    }

    private HttpResponse<String> send(String path, Body body) throws IOException, InterruptedException {
        return send(path, "multipart/form-data; boundary=" + Body.BOUNDARY, body.bytes());
    }

    private HttpResponse<String> send(String path, String contentType, byte[] body)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", bearer(artist()))
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private User artist() {
        if (artist == null) {
            artist = newUser(UserRole.ARTIST, "form-parts@example.com");
        }
        return artist;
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

        @Autowired
        MultipartConfigElement limits;

        @MultipartEndpoint
        @PostMapping(path = PROBE, consumes = MULTIPART_FORM_DATA_VALUE)
        List<String> read(MultipartHttpServletRequest request) throws IOException {
            List<String> seen = new ArrayList<>();
            for (FormPart part : new MultipartFormParts(request, limits).read()) {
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

    static final class Body {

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
