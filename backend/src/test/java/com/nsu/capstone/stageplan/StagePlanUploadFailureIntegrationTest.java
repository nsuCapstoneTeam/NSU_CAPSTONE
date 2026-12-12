package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.global.image.ImageNormalizer;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.MultiValueMap;
import software.amazon.awssdk.core.exception.SdkClientException;

/** 올리기가 실패하는 길(계약 20 §2·§6, ADR event_stage_plan/00 P·W). */
class StagePlanUploadFailureIntegrationTest extends StagePlanUploadTestBase {

    @Autowired
    DataSource dataSource;

    @Autowired
    EventService eventService;

    @MockitoSpyBean
    StagePlanStore objectStore;

    @MockitoSpyBean(name = StagePlanConfig.NORMALIZER)
    ImageNormalizer codec;

    @Test
    void 남의_행사는_403이고_없는_행사는_404이며_형식이_틀린_id는_400이다() throws Exception {
        UUID eventId = newEvent();
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        ResponseEntity<String> others = upload(stranger, eventId.toString(), photo(64, 64));
        ResponseEntity<String> missing = upload(partner, UUID.randomUUID().toString(), photo(64, 64));
        ResponseEntity<String> malformed = upload(partner, "not-a-uuid", photo(64, 64));

        assertThat(others.getStatusCode().value()).isEqualTo(403);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(malformed.getStatusCode().value()).isEqualTo(400);
        assertThat(malformed.getBody()).contains("INVALID_EVENT_ID");
        assertThat(storedKeys()).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 취소했거나_시작한_행사는_409이고_저장소에_아무것도_올리지_않는다() throws Exception {
        UUID cancelled = newEvent();
        eventService.cancel(cancelled, partner.getId());
        UUID started = newEvent();
        clock.set(Instant.parse("2026-11-06T10:00:00Z"));

        ResponseEntity<String> first = upload(partner, cancelled.toString(), photo(64, 64));
        ResponseEntity<String> second = upload(partner, started.toString(), photo(64, 64));

        assertThat(first.getStatusCode().value()).isEqualTo(409);
        assertThat(first.getBody()).contains("EVENT_CANCELLED");
        assertThat(second.getStatusCode().value()).isEqualTo(409);
        assertThat(second.getBody()).contains("EVENT_ALREADY_STARTED");
        assertThat(storedKeys()).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 파트가_file_파일_하나가_아니면_VALIDATION_ERROR다() throws Exception {
        UUID eventId = newEvent();
        byte[] file = photo(64, 64);
        Map<String, MultiValueMap<String, Object>> bodies = Map.of(
                "file 없음", parts("image", attachment(file)),
                "텍스트 파트", parts("file", "stage.png"),
                "file 두 번", parts("file", attachment(file), "file", attachment(file)),
                "다른 파트가 더 있음", parts("file", attachment(file), "memo", "안녕"));

        bodies.forEach((name, body) -> {
            ResponseEntity<String> response = send(partner, eventId.toString(), body);

            assertThat(response.getStatusCode().value()).as(name).isEqualTo(400);
            assertThat(response.getBody()).as(name).contains("VALIDATION_ERROR");
        });
        assertThat(planKeys(eventId)).isEmpty();
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 이미지가_아니거나_너무_크면_400이고_파일이_10MiB를_넘으면_413이다() throws Exception {
        UUID eventId = newEvent();

        ResponseEntity<String> notImage = upload(partner, eventId.toString(), "안녕".getBytes());
        ResponseEntity<String> tooWide = upload(partner, eventId.toString(), photo(8193, 1));
        ResponseEntity<String> tooBig = upload(partner, eventId.toString(), new byte[10 * 1024 * 1024 + 1]);

        assertThat(notImage.getStatusCode().value()).isEqualTo(400);
        assertThat(notImage.getBody()).contains("UNSUPPORTED_STAGE_PLAN_FORMAT");
        assertThat(tooWide.getStatusCode().value()).isEqualTo(400);
        assertThat(tooWide.getBody()).contains("STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE");
        assertThat(tooBig.getStatusCode().value()).isEqualTo(413);
        assertThat(storedKeys()).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 저장소에_올리지_못하면_503이고_행은_그대로며_의도_행이_남는다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);
        doThrow(SdkClientException.create("저장소에 닿지 않는다")).when(objectStore).put(anyString(), any());

        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).contains("STAGE_PLAN_UNAVAILABLE");
        assertThat(planKeys(eventId)).containsExactly(key);
        assertThat(queuedKeys()).hasSize(1).doesNotContain(key);
    }

    @Test
    void 정리_작업이_의도_행을_먼저_빌렸으면_503이고_새_객체를_지운다() throws Exception {
        UUID eventId = newEvent();
        String key = insertPlan(eventId);
        doAnswer(put -> {
                    put.callRealMethod();
                    jdbcTemplate.update(
                            "UPDATE event_stage_plan_deletions SET attempts = 1 WHERE object_key = ?",
                            put.<String>getArgument(0));
                    return null;
                })
                .when(objectStore)
                .put(anyString(), any());

        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).contains("STAGE_PLAN_UNAVAILABLE");
        assertThat(planKeys(eventId)).containsExactly(key);
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 올리는_사이에_행사가_지워지면_404이고_새_객체를_지운다() throws Exception {
        UUID eventId = newEvent();
        doAnswer(put -> {
                    put.callRealMethod();
                    eventService.delete(eventId, partner.getId());
                    return null;
                })
                .when(objectStore)
                .put(anyString(), any());

        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(planKeys(eventId)).isEmpty();
        assertThat(storedKeys()).isEmpty();
    }

    @Test
    void 다른_연결이_행사_행을_잡고_있으면_3초_뒤_BUSY다() throws Exception {
        UUID eventId = newEvent();

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT 1 FROM events WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, eventId);
                lock.executeQuery();

                long start = System.nanoTime();
                ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

                assertThat(Duration.ofNanos(System.nanoTime() - start))
                        .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
                assertThat(response.getStatusCode().value()).isEqualTo(503);
                assertThat(response.getBody()).contains("STAGE_PLAN_BUSY");
            } finally {
                holder.rollback();
            }
        }
        assertThat(planKeys(eventId)).isEmpty();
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
        List<UUID> events = List.of(newEvent(), newEvent(), newEvent());
        List<CompletableFuture<ResponseEntity<String>>> holding = events.subList(0, 2).stream()
                .map(id -> CompletableFuture.supplyAsync(() -> upload(partner, id.toString(), photo(64, 64))))
                .toList();
        try {
            assertThat(decoding.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            ResponseEntity<String> response = upload(partner, events.get(2).toString(), photo(64, 64));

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

    /** 올리기 자리는 저장소 PUT이 끝날 때까지 쥔다. 네 개가 PUT에서 멈추면 다섯 번째는 디코딩에 닿기 전에 BUSY다. */
    @Test
    void 올리기_자리_넷이_저장소_PUT에서_멈춰_있으면_다섯_번째는_BUSY다() throws Exception {
        CountDownLatch putting = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(put -> {
                    putting.countDown();
                    release.await(30, TimeUnit.SECONDS);
                    return put.callRealMethod();
                })
                .when(objectStore)
                .put(anyString(), any());
        List<UUID> events = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            events.add(newEvent());
        }
        List<CompletableFuture<ResponseEntity<String>>> holding = events.subList(0, 4).stream()
                .map(id -> CompletableFuture.supplyAsync(() -> upload(partner, id.toString(), photo(64, 64))))
                .toList();
        try {
            assertThat(putting.await(15, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            ResponseEntity<String> response = upload(partner, events.get(4).toString(), photo(64, 64));

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
            assertThat(response.getStatusCode().value()).isEqualTo(503);
            assertThat(response.getBody()).contains("STAGE_PLAN_BUSY");
        } finally {
            release.countDown();
        }
        for (CompletableFuture<ResponseEntity<String>> upload : holding) {
            assertThat(upload.get(15, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
        }
    }

    /** 같은 행사의 동시 올리기는 둘 다 성공하고, 남는 객체는 행이 가리키는 하나뿐이다(P7). */
    @Test
    void 동시에_올려도_행과_객체가_하나씩_남는다() throws Exception {
        UUID eventId = newEvent();
        byte[] file = photo(64, 64);
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                CyclicBarrier start = new CyclicBarrier(2);
                Callable<Integer> put = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return upload(partner, eventId.toString(), file)
                            .getStatusCode()
                            .value();
                };

                for (Future<Integer> status : requests.invokeAll(List.of(put, put))) {
                    assertThat(status.get()).as("%d번째", round).isEqualTo(200);
                }
                assertThat(planKeys(eventId)).as("%d번째", round).hasSize(1);
                assertThat(storedKeys()).as("%d번째", round).isEqualTo(planKeys(eventId));
            }
        }
    }
}
