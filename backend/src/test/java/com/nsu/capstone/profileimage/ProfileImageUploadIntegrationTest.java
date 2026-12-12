package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.image.ImageNormalizer;
import com.nsu.capstone.global.image.ImageNormalizerTest;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.awt.Color;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

/** 올리기는 실제 Tomcat의 multipart 파싱과 LocalStack으로 확인한다(ADR profile_image/00 P). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class ProfileImageUploadIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @MockitoSpyBean
    private ProfileImageStore objectStore;

    @MockitoSpyBean(name = ProfileImageConfig.NORMALIZER)
    private ImageNormalizer codec;

    @Test
    void 처음_올리면_다시_그린_JPEG를_저장하고_행을_만든다() {
        ResponseEntity<String> response = upload(artist, photo(1024, 768));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(imageKeys(artist)).hasSize(1);
        String key = imageKeys(artist).getFirst();
        assertThat(storedKeys()).containsExactly(key);
        HeadObjectResponse object =
                S3.headObject(request -> request.bucket(BUCKET).key(key));
        assertThat(object.contentType()).isEqualTo("image/jpeg");
        assertThat(object.cacheControl()).isEqualTo("private, no-cache");
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT width, height, byte_size FROM profile_images WHERE user_id = ?", artist.getId()))
                .containsEntry("width", 512)
                .containsEntry("height", 384)
                .containsEntry("byte_size", object.contentLength().intValue());
        // 확정된 키는 삭제 대기열에 남지 않는다
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 다시_올리면_키를_바꾸고_응답_전에_옛_객체를_지운다() {
        upload(artist, photo(64, 64));
        String oldKey = imageKeys(artist).getFirst();

        assertThat(upload(artist, photo(64, 64)).getStatusCode().value()).isEqualTo(200);

        String newKey = imageKeys(artist).getFirst();
        assertThat(newKey).isNotEqualTo(oldKey);
        assertThat(storedKeys()).containsExactly(newKey);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM profile_image_deletions WHERE deleted_at IS NOT NULL", String.class))
                .containsExactly(oldKey);
    }

    /** 두 수용 기준(자기 이미지를 올리고 바꾸고 지운다 / 다른 사용자의 이미지는 바꿀 수 없다)을 한 흐름으로 고정한다. */
    @Test
    void 행사관계자가_올리고_바꾸고_지워도_아티스트의_이미지는_그대로다() throws Exception {
        upload(artist, photo(64, 64));
        String artistKey = imageKeys(artist).getFirst();

        assertThat(upload(partner, photo(64, 64)).getStatusCode().value()).isEqualTo(200);
        String firstKey = imageKeys(partner).getFirst();
        assertThat(firstKey).isNotEqualTo(artistKey);
        assertThat(imageKeys(artist)).containsExactly(artistKey);
        assertThat(storedKeys()).containsExactlyInAnyOrder(artistKey, firstKey);
        mockMvc.perform(get("/api/v1/me/event-partner-profile").header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileImageUrl").value(containsString(firstKey)));

        assertThat(upload(partner, photo(64, 64)).getStatusCode().value()).isEqualTo(200);
        String secondKey = imageKeys(partner).getFirst();
        assertThat(secondKey).isNotIn(artistKey, firstKey);
        assertThat(imageKeys(artist)).containsExactly(artistKey);
        assertThat(storedKeys()).containsExactlyInAnyOrder(artistKey, secondKey);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM profile_image_deletions WHERE deleted_at IS NOT NULL", String.class))
                .containsExactly(firstKey);

        assertThat(remove(partner)).isEqualTo(204);
        assertThat(imageKeys(partner)).isEmpty();
        assertThat(imageKeys(artist)).containsExactly(artistKey);
        assertThat(storedKeys()).containsExactly(artistKey);
        assertThat(queuedKeys()).doesNotContain(artistKey);
        mockMvc.perform(get("/api/v1/me/event-partner-profile").header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileImageUrl").value((Object) null));
    }

    @Test
    void 정지된_계정은_403이고_저장소에_아무것도_올리지_않는다() {
        changeStatus(artist, "SUSPENDED");

        ResponseEntity<String> response = upload(artist, photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody()).contains("ACCESS_DENIED");
        assertThat(storedKeys()).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    /** 저장 트랜잭션이 계정 행을 잠근 동안 탈퇴는 기다리고, 커밋 뒤 탈퇴 트리거가 새 이미지까지 지운다(W4). */
    @Test
    void 저장_중의_탈퇴는_기다렸다가_새_이미지까지_파기한다() throws Exception {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            // 올린 직후 의도 행을 잡아, 저장 트랜잭션을 계정 확인 뒤에 멈춘다
            doAnswer(put -> {
                        put.callRealMethod();
                        try (PreparedStatement lock = holder.prepareStatement(
                                "SELECT 1 FROM profile_image_deletions WHERE object_key = ? FOR UPDATE")) {
                            lock.setString(1, put.getArgument(0));
                            lock.executeQuery();
                        }
                        return null;
                    })
                    .when(objectStore)
                    .put(anyString(), any());
            CompletableFuture<ResponseEntity<String>> upload =
                    CompletableFuture.supplyAsync(() -> upload(artist, photo(64, 64)));
            awaitLockWait("DELETE FROM profile_image_deletions%");

            CompletableFuture<Void> withdrawal = CompletableFuture.runAsync(() -> changeStatus(artist, "WITHDRAWN"));
            awaitLockWait("UPDATE users%");
            holder.rollback();

            assertThat(upload.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
            withdrawal.get(10, TimeUnit.SECONDS);
        }
        assertThat(imageKeys(artist)).isEmpty();
        assertThat(queuedKeys()).containsExactlyElementsOf(storedKeys());
    }

    @Test
    void 올리는_사이에_탈퇴가_커밋되면_403이고_새_객체를_지운다() {
        doAnswer(put -> {
                    put.callRealMethod();
                    changeStatus(artist, "WITHDRAWN");
                    return null;
                })
                .when(objectStore)
                .put(anyString(), any());

        ResponseEntity<String> response = upload(artist, photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(imageKeys(artist)).isEmpty();
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 다른_연결이_이미지_행을_잡고_있으면_3초_뒤_BUSY다() throws Exception {
        String key = insertImage(artist);

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock =
                    holder.prepareStatement("SELECT 1 FROM profile_images WHERE user_id = ? FOR UPDATE")) {
                lock.setObject(1, artist.getId());
                lock.executeQuery();

                long start = System.nanoTime();
                ResponseEntity<String> response = upload(artist, photo(64, 64));

                assertThat(Duration.ofNanos(System.nanoTime() - start))
                        .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
                assertThat(response.getStatusCode().value()).isEqualTo(503);
                assertThat(response.getBody()).contains("PROFILE_IMAGE_BUSY");
            } finally {
                holder.rollback();
            }
        }
        assertThat(imageKeys(artist)).containsExactly(key);
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 저장소에_올리지_못하면_503이고_행은_그대로며_의도_행이_남는다() {
        String key = insertImage(artist);
        doThrow(SdkClientException.create("저장소에 닿지 않는다")).when(objectStore).put(anyString(), any());

        ResponseEntity<String> response = upload(artist, photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).contains("PROFILE_IMAGE_UNAVAILABLE");
        assertThat(imageKeys(artist)).containsExactly(key);
        assertThat(queuedKeys()).hasSize(1).doesNotContain(key);
    }

    @Test
    void 정리_작업이_의도_행을_먼저_빌렸으면_503이고_새_객체를_지운다() {
        String key = insertImage(artist);
        doAnswer(put -> {
                    put.callRealMethod();
                    jdbcTemplate.update(
                            "UPDATE profile_image_deletions SET attempts = 1 WHERE object_key = ?",
                            put.<String>getArgument(0));
                    return null;
                })
                .when(objectStore)
                .put(anyString(), any());

        ResponseEntity<String> response = upload(artist, photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).contains("PROFILE_IMAGE_UNAVAILABLE");
        assertThat(imageKeys(artist)).containsExactly(key);
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 파트가_image_파일_하나가_아니면_VALIDATION_ERROR다() {
        byte[] file = photo(64, 64);
        Map<String, MultiValueMap<String, Object>> bodies = Map.of(
                "image 없음", parts("other", attachment(file)),
                "텍스트 파트", parts("image", "me.png"),
                "image 두 번", parts("image", attachment(file), "image", attachment(file)),
                "다른 파트가 더 있음", parts("image", attachment(file), "memo", "안녕"));

        bodies.forEach((name, body) -> {
            ResponseEntity<String> response = send(artist, body);

            assertThat(response.getStatusCode().value()).as(name).isEqualTo(400);
            assertThat(response.getBody()).as(name).contains("VALIDATION_ERROR");
        });
        assertThat(imageKeys(artist)).isEmpty();
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 디코딩_자리_둘이_모두_차_있으면_3초_기다린_뒤_BUSY다() throws Exception {
        CountDownLatch decoding = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(normalize -> {
                    decoding.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    return normalize.callRealMethod();
                })
                .when(codec)
                .normalize(any());
        User second = newUser(UserRole.ARTIST, "second@example.com");
        User third = newUser(UserRole.ARTIST, "third@example.com");
        List<CompletableFuture<ResponseEntity<String>>> holding = Stream.of(artist, second)
                .map(user -> CompletableFuture.supplyAsync(() -> upload(user, photo(64, 64))))
                .toList();
        try {
            assertThat(decoding.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            ResponseEntity<String> response = upload(third, photo(64, 64));

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
            assertThat(response.getStatusCode().value()).isEqualTo(503);
            assertThat(response.getBody()).contains("PROFILE_IMAGE_BUSY");
        } finally {
            release.countDown();
        }
        for (CompletableFuture<ResponseEntity<String>> upload : holding) {
            assertThat(upload.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
        }
    }

    /** 같은 사용자의 동시 올리기는 둘 다 성공하고, 남는 객체는 행이 가리키는 하나뿐이다(P12). */
    @Test
    void 동시에_올려도_행과_객체가_하나씩_남는다() throws Exception {
        byte[] file = photo(64, 64);
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                CyclicBarrier start = new CyclicBarrier(2);
                Callable<Integer> put = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return upload(artist, file).getStatusCode().value();
                };

                for (Future<Integer> status : requests.invokeAll(List.of(put, put))) {
                    assertThat(status.get()).as("%d번째", round).isEqualTo(200);
                }
                assertThat(imageKeys(artist)).as("%d번째", round).hasSize(1);
                assertThat(storedKeys()).as("%d번째", round).isEqualTo(imageKeys(artist));
            }
        }
    }

    /** 응답의 주소로 저장한 이미지를 받는다. 브라우저 캐시는 주소 만료를 넘기지 않는다(P2, R10). */
    @Test
    void 응답의_서명_주소로_저장한_JPEG를_받는다() throws Exception {
        ResponseEntity<String> response = upload(artist, photo(64, 64));

        URI url = URI.create(
                objectMapper.readTree(response.getBody()).get("profileImageUrl").asString());
        HttpResponse<byte[]> image;
        try (HttpClient browser = HttpClient.newHttpClient()) {
            image = browser.send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.body())
                .isEqualTo(S3.getObjectAsBytes(request ->
                                request.bucket(BUCKET).key(imageKeys(artist).getFirst()))
                        .asByteArray());
        assertThat(image.headers().firstValue("Cache-Control")).contains("private, must-revalidate");
        assertThat(ZonedDateTime.parse(
                                image.headers().firstValue("Expires").orElseThrow(),
                                DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant())
                .isBetween(
                        Instant.now().plus(Duration.ofMinutes(9)), Instant.now().plus(Duration.ofMinutes(10)));
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void 주소_서명에_실패해도_저장은_성공이고_주소만_null이다(CapturedOutput output) {
        doThrow(SdkClientException.create("자격 증명을 얻지 못했다")).when(objectStore).presign(anyString(), any());

        ResponseEntity<String> response = upload(artist, photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("{\"profileImageUrl\":null}");
        assertThat(imageKeys(artist)).hasSize(1);
        assertThat(output.getAll()).containsOnlyOnce("프로필 이미지 주소를 만들지 못했다");
    }

    @Test
    void 서명_주소는_로그에_남지_않는다(CapturedOutput output) throws Exception {
        String url = objectMapper
                .readTree(upload(artist, photo(64, 64)).getBody())
                .get("profileImageUrl")
                .asString();

        assertThat(url).contains("X-Amz-Signature=");
        assertThat(output.getAll()).doesNotContain("X-Amz-Signature");
    }

    @Test
    void 파일이_10MiB를_넘으면_413이다() {
        ResponseEntity<String> response = upload(artist, new byte[10 * 1024 * 1024 + 1]);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
    }

    private static MultiValueMap<String, Object> parts(Object... namesAndValues) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            body.add((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return body;
    }

    private void awaitLockWait(String queryPattern) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                        Integer.class,
                        queryPattern)
                == 0) {
            assertThat(System.nanoTime()).as("%s 문장이 잠금을 기다린다", queryPattern).isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    static byte[] photo(int width, int height) {
        return ImageNormalizerTest.encode(ImageNormalizerTest.filled(width, height, Color.BLUE), "png");
    }

    ResponseEntity<String> upload(User caller, byte[] file) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("image", attachment(file));
        return send(caller, body);
    }

    static ByteArrayResource attachment(byte[] file) {
        return new ByteArrayResource(file) {
            @Override
            public String getFilename() {
                return "me.png";
            }
        };
    }

    int remove(User caller) {
        return RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .build()
                .delete()
                .uri("/api/v1/me/profile-image")
                .header("Authorization", bearer(caller))
                .exchange((request, response) -> response.getStatusCode().value());
    }

    ResponseEntity<String> send(User caller, MultiValueMap<String, Object> body) {
        // 기본 요청 factory(Apache HttpClient)는 503을 받은 PUT을 한 번 더 보낸다. 요청 하나의 결과를 보려고 JDK 클라이언트를 쓴다
        return RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .build()
                .method(HttpMethod.PUT)
                .uri("/api/v1/me/profile-image")
                .header("Authorization", bearer(caller))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .headers(response.getHeaders())
                        .body(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }
}
