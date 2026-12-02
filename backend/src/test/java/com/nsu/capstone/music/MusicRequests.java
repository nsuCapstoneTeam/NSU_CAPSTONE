package com.nsu.capstone.music;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** 곡 업로드 API를 실제 서버에 부르는 요청 */
final class MusicRequests {

    private MusicRequests() {}

    static MultipartFormPartsTomcatIntegrationTest.Body validUpload(byte[] audio) {
        return uploadText("false").file("file", "spring.mp3", "audio/mpeg", audio);
    }

    static MultipartFormPartsTomcatIntegrationTest.Body uploadText(String hasThirdPartyRights) {
        return new MultipartFormPartsTomcatIntegrationTest.Body()
                .text("title", "  봄비 ")
                .text("isCover", "false")
                .text("isOwnComposition", "true")
                .text("hasThirdPartyRights", hasThirdPartyRights)
                .text("isCollectivelyManaged", "false")
                .text("isRightsWarranted", "true")
                .text("rightsWarrantyVersion", "v1");
    }

    /** 필수 파트가 빠져, 본문을 해석하면 400이 되는 요청 */
    static MultipartFormPartsTomcatIntegrationTest.Body brokenUpload() {
        return new MultipartFormPartsTomcatIntegrationTest.Body().text("title", "봄비");
    }

    static MultipartFormPartsTomcatIntegrationTest.Body registration(String number, byte[] certificate) {
        return new MultipartFormPartsTomcatIntegrationTest.Body()
                .text("registrationNumber", number)
                .file("certificate", "certificate.pdf", "application/pdf", certificate);
    }

    static HttpResponse<String> submitRegistration(
            int port, String authorization, String musicId, MultipartFormPartsTomcatIntegrationTest.Body body)
            throws IOException, InterruptedException {
        return send(port, "PUT", "/api/v1/me/music/" + musicId + "/copyright-registration", authorization, body);
    }

    static HttpResponse<String> upload(
            int port, String authorization, MultipartFormPartsTomcatIntegrationTest.Body body)
            throws IOException, InterruptedException {
        return send(port, "POST", "/api/v1/me/music", authorization, body);
    }

    private static HttpResponse<String> send(
            int port,
            String method,
            String path,
            String authorization,
            MultipartFormPartsTomcatIntegrationTest.Body body)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", authorization)
                .header(
                        "Content-Type",
                        "multipart/form-data; boundary=" + MultipartFormPartsTomcatIntegrationTest.Body.BOUNDARY)
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body.bytes()))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
