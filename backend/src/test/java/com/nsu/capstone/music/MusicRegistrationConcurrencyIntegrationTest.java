package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.registration;
import static com.nsu.capstone.music.MusicRequests.submitRegistration;
import static com.nsu.capstone.music.MusicRequests.upload;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** 같은 아티스트의 등록 정보 제출 둘이 겹치는 경우(04 §5 "동시 등록번호 제출", "등록 정보 저장"). 쓰기 허가는 설정 기본값이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu89-test",
            "music.registry.provider=DEMO",
            "music.registry.demo.registration-number=DEMO-C-2026-000001",
            "music.registry.demo.classification=음악",
            "music.registry.demo.title=봄비",
            "music.registry.demo.holder-name=가상작곡가",
            "user-request-limit.budgets.music.capacity=1000",
            "user-request-limit.budgets.music.refill-every=PT1S"
        })
class MusicRegistrationConcurrencyIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String NUMBER = "DEMO-C-2026-000001";

    private static final byte[] PDF = HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a");

    @LocalServerPort
    int port;

    @Autowired
    private RecordingObjectStore store;

    @MockitoSpyBean
    private CopyrightRegistry registry;

    private User artist;

    private String first;

    private String second;

    @BeforeEach
    void artistWithTwoSongsOfSameTitle() throws Exception {
        store.reset();
        artist = newUser(UserRole.ARTIST, "registration-race@example.com");
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, artist.getId(), "가상작곡가");
        first = uploadSong("mpeg1-stereo-60s");
        second = uploadSong("mpeg1-mono-60s");
        store.reset();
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
    void 제목이_같은_두_곡에_같은_번호를_동시에_내면_하나만_200이고_진_요청의_등록증은_남지_않는다() throws Exception {
        CyclicBarrier bothMatched = new CyclicBarrier(2);
        doAnswer(call -> {
                    // 두 요청 모두 저장 전 확인과 대조를 지난 뒤에 저장을 겨룬다
                    bothMatched.await(20, TimeUnit.SECONDS);
                    return call.callRealMethod();
                })
                .when(registry)
                .lookup(any());
        CyclicBarrier bothStoring = new CyclicBarrier(2);
        store.beforePut = () -> awaitBriefly(bothStoring);

        List<HttpResponse<String>> responses = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpResponse<String>> one = executor.submit(() -> submit(first));
            Future<HttpResponse<String>> other = executor.submit(() -> submit(second));
            responses.add(one.get(30, TimeUnit.SECONDS));
            responses.add(other.get(30, TimeUnit.SECONDS));
        }

        assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 409);
        assertThat(responses)
                .filteredOn(response -> response.statusCode() == 409)
                .extracting(response -> code(response))
                .containsExactly("COPYRIGHT_REGISTRATION_ALREADY_USED");
        List<String> certificates = jdbcTemplate.queryForList(
                "SELECT registration_certificate_key FROM music WHERE registration_number IS NOT NULL", String.class);
        assertThat(certificates).hasSize(1);
        assertThat(store.puts).containsExactlyElementsOf(certificates);
    }

    @Test
    void 앞_제출이_잠금을_오래_잡으면_뒤_제출은_등록증을_올리지_않고_503_COPYRIGHT_REGISTRATION_BUSY다() throws Exception {
        CountDownLatch storing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean holder = new AtomicBoolean(true);
        store.beforePut = () -> {
            if (holder.getAndSet(false)) {
                storing.countDown();
                await(release);
            }
        };
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpResponse<String>> holding = executor.submit(() -> submit(first));
            try {
                assertThat(storing.await(20, TimeUnit.SECONDS)).isTrue();

                HttpResponse<String> refused = submit(second);

                assertThat(refused.statusCode()).isEqualTo(503);
                assertThat(code(refused)).isEqualTo("COPYRIGHT_REGISTRATION_BUSY");
                assertThat(store.puts).isEmpty();
            } finally {
                release.countDown();
            }
            assertThat(holding.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        }
    }

    /** 상대가 잠금에서 기다리면 1초 뒤에 지나간다. 잠금이 없으면 둘 다 저장까지 와서 겹침이 드러난다. */
    private static void awaitBriefly(CyclicBarrier barrier) {
        try {
            barrier.await(1, TimeUnit.SECONDS);
        } catch (TimeoutException | BrokenBarrierException e) {
            // 상대가 저장까지 오지 못했다
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("저장 중인 요청의 대기가 끊겼다", e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("시험이 저장 중인 요청을 풀어 주지 않았다");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("저장 중인 요청의 대기가 끊겼다", e);
        }
    }

    private static String code(HttpResponse<String> response) {
        return JSON.readTree(response.body()).path("code").asString();
    }

    private HttpResponse<String> submit(String song) throws IOException, InterruptedException {
        return submitRegistration(port, bearer(artist), song, registration(NUMBER, PDF));
    }

    private String uploadSong(String fixture) throws IOException, InterruptedException {
        HttpResponse<String> response = upload(port, bearer(artist), validUpload(lameMp3(fixture)));
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body()).path("musicId").asString();
    }
}
