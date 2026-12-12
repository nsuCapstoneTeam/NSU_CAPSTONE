package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.global.image.ImageNormalizer;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/** 프로필 이미지와 무대 도면은 디코딩 자리 둘을 함께 쓴다(계약 20 §10 5번, ADR event_stage_plan/00 C3). */
class StagePlanDecodeSlotSharingIntegrationTest extends StagePlanUploadTestBase {

    private static final String PROFILE_BUCKET = "profile-image-sharing-test";

    @MockitoSpyBean(name = StagePlanConfig.NORMALIZER)
    ImageNormalizer stagePlanCodec;

    @MockitoSpyBean(name = "profileImageNormalizer")
    ImageNormalizer profileCodec;

    @BeforeAll
    static void createProfileBucket() {
        S3.createBucket(bucket -> bucket.bucket(PROFILE_BUCKET));
    }

    /** 올린 프로필 이미지 행이 users를 참조해 다음 테스트의 사용자 정리가 막히므로, 행과 버킷 객체를 지운다. */
    @AfterEach
    void deleteProfileImages() {
        jdbcTemplate.update("DELETE FROM profile_images");
        jdbcTemplate.update("DELETE FROM profile_image_deletions");
        S3.listObjectsV2(request -> request.bucket(PROFILE_BUCKET))
                .contents()
                .forEach(object -> S3.deleteObject(
                        request -> request.bucket(PROFILE_BUCKET).key(object.key())));
    }

    @DynamicPropertySource
    static void profileStorage(DynamicPropertyRegistry registry) {
        registry.add("profile-image.storage.enabled", () -> "true");
        registry.add("profile-image.storage.bucket", () -> PROFILE_BUCKET);
        registry.add("profile-image.storage.region", LOCALSTACK::getRegion);
        registry.add(
                "profile-image.storage.endpoint", () -> LOCALSTACK.getEndpoint().toString());
        registry.add("profile-image.sweep-interval", () -> "PT1H");
    }

    @Test
    void 프로필_이미지가_자리_둘을_잡고_있으면_도면_올리기는_BUSY다() throws Exception {
        CountDownLatch decoding = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        hold(profileCodec, decoding, release);
        UUID eventId = newEvent();
        List<CompletableFuture<ResponseEntity<String>>> holding = List.of(
                        newUser(UserRole.ARTIST, "first@example.com"), newUser(UserRole.ARTIST, "second@example.com"))
                .stream()
                .map(user -> CompletableFuture.supplyAsync(() -> uploadProfileImage(user)))
                .toList();
        try {
            assertThat(decoding.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
            assertThat(response.getStatusCode().value()).isEqualTo(503);
            assertThat(response.getBody()).contains("STAGE_PLAN_BUSY");
        } finally {
            release.countDown();
        }
        for (CompletableFuture<ResponseEntity<String>> upload : holding) {
            assertThat(upload.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
        }
    }

    @Test
    void 도면이_자리_둘을_잡고_있으면_프로필_이미지_올리기는_BUSY다() throws Exception {
        CountDownLatch decoding = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        hold(stagePlanCodec, decoding, release);
        List<UUID> events = List.of(newEvent(), newEvent());
        List<CompletableFuture<ResponseEntity<String>>> holding = events.stream()
                .map(id -> CompletableFuture.supplyAsync(() -> upload(partner, id.toString(), photo(64, 64))))
                .toList();
        try {
            assertThat(decoding.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            ResponseEntity<String> response = uploadProfileImage(newUser(UserRole.ARTIST, "third@example.com"));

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

    private static void hold(ImageNormalizer codec, CountDownLatch decoding, CountDownLatch release) {
        doAnswer(normalize -> {
                    decoding.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    return normalize.callRealMethod();
                })
                .when(codec)
                .normalize(any());
    }

    private ResponseEntity<String> uploadProfileImage(User caller) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("image", attachment(photo(64, 64)));
        return RestClient.builder()
                .baseUrl("http://localhost:" + port())
                .requestFactory(new JdkClientHttpRequestFactory())
                .build()
                .method(HttpMethod.PUT)
                .uri("/api/v1/me/profile-image")
                .header("Authorization", bearer(caller))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .body(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }
}
