package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.image.ImageNormalizerTest;
import com.nsu.capstone.identity.domain.User;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/** 실제 Tomcat으로 올리고 지우는 테스트의 공통 요청 도구. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class StagePlanUploadTestBase extends StagePlanStorageIntegrationTestBase {

    @LocalServerPort
    private int port;

    int port() {
        return port;
    }

    static byte[] photo(int width, int height) {
        return ImageNormalizerTest.encode(ImageNormalizerTest.filled(width, height, Color.BLUE), "png");
    }

    ResponseEntity<String> upload(User caller, String eventId, byte[] file) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", attachment(file));
        return send(caller, eventId, body);
    }

    /** 파일 이름과 파트의 Content-Type을 지정해 올린다. */
    ResponseEntity<String> uploadAs(User caller, String eventId, byte[] file, String fileName, String contentType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(contentType));
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add(
                "file",
                new HttpEntity<>(
                        new ByteArrayResource(file) {
                            @Override
                            public String getFilename() {
                                return fileName;
                            }
                        },
                        headers));
        return send(caller, eventId, body);
    }

    static ByteArrayResource attachment(byte[] file) {
        return new ByteArrayResource(file) {
            @Override
            public String getFilename() {
                return "stage.png";
            }
        };
    }

    ResponseEntity<String> send(User caller, String eventId, MultiValueMap<String, Object> body) {
        // 기본 요청 factory(Apache HttpClient)는 503을 받은 PUT을 한 번 더 보낸다. 요청 하나의 결과를 보려고 JDK 클라이언트를 쓴다
        return RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .build()
                .method(HttpMethod.PUT)
                .uri("/api/v1/events/" + eventId + "/stage-plan")
                .header("Authorization", bearer(caller))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .headers(response.getHeaders())
                        .body(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    ResponseEntity<String> remove(User caller, String eventId) {
        return RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .build()
                .delete()
                .uri("/api/v1/events/" + eventId + "/stage-plan")
                .header("Authorization", bearer(caller))
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .body(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    static MultiValueMap<String, Object> parts(Object... namesAndValues) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            body.add((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return body;
    }
}
