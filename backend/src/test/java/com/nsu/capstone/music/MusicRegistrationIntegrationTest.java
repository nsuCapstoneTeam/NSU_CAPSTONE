package com.nsu.capstone.music;

import static com.nsu.capstone.music.MusicFixtures.lameMp3;
import static com.nsu.capstone.music.MusicRequests.registration;
import static com.nsu.capstone.music.MusicRequests.submitRegistration;
import static com.nsu.capstone.music.MusicRequests.upload;
import static com.nsu.capstone.music.MusicRequests.validUpload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.identity.IdentityFixtures;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 저작권 등록 정보 제출 API(04 §3). 실제 Tomcat, PostgreSQL, 시연용 가상 등록부를 쓰고 저장소만 대역이다. */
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
            "music.write-permits=1",
            "user-request-limit.budgets.music.capacity=1000",
            "user-request-limit.budgets.music.refill-every=PT1S"
        })
class MusicRegistrationIntegrationTest extends EventIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String NUMBER = "DEMO-C-2026-000001";

    private static final String HOLDER = "가상작곡가";

    private static final byte[] PDF = HexFormat.of().parseHex("255044462d312e370a25e2e3cfd30a");

    @LocalServerPort
    int port;

    @Autowired
    private RecordingObjectStore store;

    @MockitoSpyBean
    private IdentityVerifications identities;

    @MockitoSpyBean
    private CopyrightRegistry registry;

    private User artist;

    private UUID verificationId;

    private String musicId;

    @BeforeEach
    void artistWithSong() throws Exception {
        store.reset();
        artist = newUser(UserRole.ARTIST, "registration-artist@example.com");
        verificationId = IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, artist.getId(), HOLDER);
        musicId = uploadSong(artist, "mpeg1-stereo-60s");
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
    void 등록부와_일치하면_200이고_등록정보_일치를_남기며_근거는_DECLARED_그대로다() throws Exception {
        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode music = JSON.readTree(response.body());
        assertThat(music.path("musicId").asString()).isEqualTo(musicId);
        assertThat(music.path("rights").path("isRegistrationMatched").asBoolean())
                .isTrue();
        assertThat(music.path("rights").path("registrySource").asString()).isEqualTo("DEMO");
        assertThat(music.path("rights").path("basis").asString()).isEqualTo("DECLARED");
        Map<String, Object> row = registrationRow(musicId);
        assertThat(row)
                .containsEntry("registration_number", NUMBER)
                .containsEntry("registration_registry", "DEMO")
                .containsEntry("registration_identity_verification_id", verificationId)
                .containsEntry("rights_basis", "DECLARED");
        String certificateKey = (String) row.get("registration_certificate_key");
        assertThat(certificateKey).startsWith("private/rights-evidence/");
        assertThat(store.puts).containsExactly(certificateKey);
        assertThat(store.contentTypes).containsEntry(certificateKey, "application/pdf");
    }

    @Test
    void 본인확인이_없는_아티스트의_등록_정보_제출은_403_IDENTITY_VERIFICATION_REQUIRED다() throws Exception {
        jdbcTemplate.update("DELETE FROM identity_verifications");

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 403, "IDENTITY_VERIFICATION_REQUIRED");
    }

    @Test
    void 검사_뒤에_정지된_아티스트의_등록_정보_제출은_본인확인이_아니라_ACCESS_DENIED다() throws Exception {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        doAnswer(call -> {
                    jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());
                    return call.callRealMethod();
                })
                .when(identities)
                .registryMatchIdentity(any());

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 403, "ACCESS_DENIED");
    }

    @Test
    void SANDBOX_본인확인은_이름이_없어_403_IDENTITY_NAME_UNAVAILABLE이다() throws Exception {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 403, "IDENTITY_NAME_UNAVAILABLE");
    }

    @Test
    void 정지된_계정은_곡_식별자를_보기_전에_403_ACCESS_DENIED다() throws Exception {
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", artist.getId());

        HttpResponse<String> response = submit(artist, "not-a-uuid", registration(NUMBER, PDF));

        assertRejected(response, 403, "ACCESS_DENIED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "1-1-1-1-1"})
    void 정규형_UUID가_아닌_곡_식별자는_400_INVALID_MUSIC_ID다(String raw) throws Exception {
        HttpResponse<String> response = submit(artist, raw, registration(NUMBER, PDF));

        assertRejected(response, 400, "INVALID_MUSIC_ID");
    }

    @Test
    void 남의_곡은_본인확인을_보기_전에_404_MUSIC_NOT_FOUND다() throws Exception {
        User other = newUser(UserRole.ARTIST, "registration-other@example.com");

        HttpResponse<String> response = submit(other, musicId, registration(NUMBER, PDF));

        assertRejected(response, 404, "MUSIC_NOT_FOUND");
    }

    @Test
    void 중단된_곡의_등록_정보_제출은_409_MUSIC_RIGHTS_SUSPENDED다() throws Exception {
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", UUID.fromString(musicId));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 409, "MUSIC_RIGHTS_SUSPENDED");
    }

    @Test
    void PDF_JPEG_PNG가_아닌_등록증은_400_UNSUPPORTED_CERTIFICATE_FORMAT이다() throws Exception {
        byte[] text = "등록증이 아닌 글".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, text));

        assertRejected(response, 400, "UNSUPPORTED_CERTIFICATE_FORMAT");
    }

    @Test
    void 등록증이_5MiB를_1바이트_넘으면_413_CERTIFICATE_TOO_LARGE다() throws Exception {
        byte[] large = Arrays.copyOf(PDF, 5 * 1024 * 1024 + 1);

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, large));

        assertRejected(response, 413, "CERTIFICATE_TOO_LARGE");
    }

    @Test
    void 내_다른_곡이_쓴_등록번호는_등록부를_보기_전에_409_COPYRIGHT_REGISTRATION_ALREADY_USED다() throws Exception {
        assertThat(submit(artist, musicId, registration(NUMBER, PDF)).statusCode())
                .isEqualTo(200);
        musicId = uploadSong(artist, "mpeg1-mono-60s");
        store.reset();

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 409, "COPYRIGHT_REGISTRATION_ALREADY_USED");
    }

    @Test
    void 등록부에_없는_번호는_400_COPYRIGHT_REGISTRATION_MISMATCH다() throws Exception {
        HttpResponse<String> response = submit(artist, musicId, registration("DEMO-C-2026-999999", PDF));

        assertRejected(response, 400, "COPYRIGHT_REGISTRATION_MISMATCH");
    }

    @Test
    void 등록부_조회는_사용자당_1시간_10회이고_넘으면_Retry_After와_함께_429다() throws Exception {
        var unknown = registration("DEMO-C-2026-999999", PDF);
        for (int i = 0; i < 10; i++) {
            assertThat(submit(artist, musicId, unknown).statusCode()).isEqualTo(400);
        }

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 429, "TOO_MANY_REQUESTS");
        // 시험 시계는 정각이라 창이 끝날 때까지 한 시간이 남았다
        assertThat(response.headers().firstValue("Retry-After")).hasValue("3600");
    }

    @Test
    void 쓰기_허가가_다_차면_등록증을_올리지_않고_503_COPYRIGHT_REGISTRATION_BUSY다() throws Exception {
        User other = namedArtist("registration-waiting@example.com");
        String otherSong = uploadSong(other, "mpeg1-stereo-60s");
        store.reset();
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        store.beforePut = () -> {
            if (first.getAndSet(false)) {
                writing.countDown();
                await(release);
            }
        };
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpResponse<String>> holding =
                    executor.submit(() -> submit(artist, musicId, registration(NUMBER, PDF)));
            try {
                assertThat(writing.await(20, TimeUnit.SECONDS)).isTrue();

                HttpResponse<String> refused = submit(other, otherSong, registration(NUMBER, PDF));

                assertThat(refused.statusCode()).isEqualTo(503);
                assertThat(JSON.readTree(refused.body()).path("code").asString())
                        .isEqualTo("COPYRIGHT_REGISTRATION_BUSY");
                assertThat(store.puts).isEmpty();
            } finally {
                release.countDown();
            }
            assertThat(holding.get(20, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void 등록부를_조회하는_사이_지운_곡은_저장_전에_404이고_등록증을_올리지_않는다() throws Exception {
        duringLookup(() -> jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?",
                UUID.fromString(musicId)));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 404, "MUSIC_NOT_FOUND");
    }

    @Test
    void 등록부를_조회하는_사이_아티스트가_곡을_지우면_저장_전에_404이고_등록증을_올리지_않는다() throws Exception {
        duringLookup(() -> assertThat(deleteStatus()).isEqualTo(204));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 404, "MUSIC_NOT_FOUND");
    }

    @Test
    void 등록_정보_제출이_먼저_커밋된_곡을_지우면_새_등록증도_지운다() throws Exception {
        HttpResponse<String> submitted = submit(artist, musicId, registration(NUMBER, PDF));
        assertThat(submitted.statusCode()).isEqualTo(200);
        List<String> certificates = List.copyOf(store.puts);

        assertThat(deleteStatus()).isEqualTo(204);

        assertThat(certificates).hasSize(1);
        assertThat(store.deletes).containsAll(certificates);
    }

    private int deleteStatus() {
        try {
            return mockMvc.perform(delete("/api/v1/me/music/" + musicId).header("Authorization", bearer(artist)))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 등록부를_조회하는_사이_중단된_곡은_저장_전에_409이고_등록증을_올리지_않는다() throws Exception {
        duringLookup(() ->
                jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", UUID.fromString(musicId)));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 409, "MUSIC_RIGHTS_SUSPENDED");
    }

    @Test
    void 등록부를_조회하는_사이_내_다른_곡이_쓴_번호는_저장_전에_409이고_등록증을_올리지_않는다() throws Exception {
        String otherSong = uploadSong(artist, "mpeg1-mono-60s");
        store.reset();
        duringLookup(() -> giveNumber(otherSong));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 409, "COPYRIGHT_REGISTRATION_ALREADY_USED");
    }

    @Test
    void 저장_중에_다른_곡이_같은_번호를_쓰면_409이고_올린_등록증을_지운다() throws Exception {
        String otherSong = uploadSong(artist, "mpeg1-mono-60s");
        store.reset();
        // 같은 스레드에서 쓰면 요청의 트랜잭션에 참여하므로 다른 스레드에서 쓴다
        store.beforePut =
                () -> CompletableFuture.runAsync(() -> giveNumber(otherSong)).join();

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(response.body()).path("code").asString())
                .isEqualTo("COPYRIGHT_REGISTRATION_ALREADY_USED");
        assertThat(registrationRow(musicId)).containsEntry("registration_number", null);
        assertThat(store.puts).hasSize(1);
        assertThat(store.deletes).containsExactlyElementsOf(store.puts);
    }

    @Test
    void 다시_제출하면_새_등록증으로_바꾸고_이전_등록증을_지운다() throws Exception {
        assertThat(submit(artist, musicId, registration(NUMBER, PDF)).statusCode())
                .isEqualTo(200);
        Object previous = registrationRow(musicId).get("registration_certificate_key");
        store.reset();

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(200);
        Object current = registrationRow(musicId).get("registration_certificate_key");
        assertThat(current).isNotEqualTo(previous);
        assertThat(store.puts).containsExactly((String) current);
        assertThat(store.deletes).containsExactly((String) previous);
    }

    @Test
    void 함께_오른_공동_권리자는_먼저_낸_아티스트가_있어도_같은_번호로_통과한다() throws Exception {
        User other = namedArtist("registration-co-holder@example.com");
        String otherSong = uploadSong(other, "mpeg1-stereo-60s");
        assertThat(submit(artist, musicId, registration(NUMBER, PDF)).statusCode())
                .isEqualTo(200);

        HttpResponse<String> response = submit(other, otherSong, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void 곡_제목이_등록부_제호와_다르면_400_COPYRIGHT_REGISTRATION_MISMATCH다() throws Exception {
        jdbcTemplate.update("UPDATE music SET title = '가을비' WHERE id = ?", UUID.fromString(musicId));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertRejected(response, 400, "COPYRIGHT_REGISTRATION_MISMATCH");
    }

    @Test
    void 실패한_재제출은_이전_등록_정보와_등록증을_남긴다() throws Exception {
        assertThat(submit(artist, musicId, registration(NUMBER, PDF)).statusCode())
                .isEqualTo(200);
        Map<String, Object> previous = registrationRow(musicId);
        store.reset();

        HttpResponse<String> response = submit(artist, musicId, registration("DEMO-C-2026-999999", PDF));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(registrationRow(musicId))
                .containsEntry("registration_number", NUMBER)
                .containsEntry("registration_certificate_key", previous.get("registration_certificate_key"))
                .containsEntry("registration_matched_at", previous.get("registration_matched_at"));
        assertThat(store.puts).isEmpty();
        assertThat(store.deletes).isEmpty();
    }

    @Test
    void 이전_등록증을_지우지_못해도_재제출은_200이다() throws Exception {
        assertThat(submit(artist, musicId, registration(NUMBER, PDF)).statusCode())
                .isEqualTo(200);
        String previous = (String) registrationRow(musicId).get("registration_certificate_key");
        store.deleteFailures.add(previous);

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(store.deletes).containsExactly(previous);
    }

    @Test
    void 등록부를_보기_전에_거절한_제출은_조회_횟수를_쓰지_않는다() throws Exception {
        byte[] text = "등록증이 아닌 글".getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < 11; i++) {
            assertThat(submit(artist, musicId, registration(NUMBER, text)).statusCode())
                    .isEqualTo(400);
        }

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void 정확히_5MiB인_등록증은_통과한다() throws Exception {
        byte[] largest = Arrays.copyOf(PDF, 5 * 1024 * 1024);

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, largest));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void 가상_등록부와_일치하기_전에는_없던_COPYRIGHT_DEMO가_Trust_Profile에_생긴다() throws Exception {
        assertThat(verificationsOf(artist)).noneMatch(item -> item.startsWith("COPYRIGHT"));

        assertThat(submit(artist, musicId, registration(NUMBER, PDF)).statusCode())
                .isEqualTo(200);

        assertThat(verificationsOf(artist)).containsExactly("IDENTITY:null", "COPYRIGHT:DEMO");
    }

    @Test
    void 신고가_없는_시연_시드_곡도_등록하면_COPYRIGHT_DEMO가_생기고_신고_칸은_null이다() throws Exception {
        jdbcTemplate.update(
                "UPDATE music SET rights_basis = 'DEMO_SEED', is_cover = NULL, is_own_composition = NULL,"
                        + " has_third_party_rights = NULL, is_collectively_managed = NULL,"
                        + " rights_warranty_version = NULL, rights_warranted_at = NULL WHERE id = ?",
                UUID.fromString(musicId));
        assertThat(verificationsOf(artist)).noneMatch(item -> item.startsWith("COPYRIGHT"));

        HttpResponse<String> response = submit(artist, musicId, registration(NUMBER, PDF));

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode song = JSON.readTree(response.body());
        assertThat(song.path("rights").path("basis").asString()).isEqualTo("DEMO_SEED");
        assertThat(List.of("isCover", "isOwnComposition", "hasThirdPartyRights", "isCollectivelyManaged"))
                .allSatisfy(
                        field -> assertThat(song.get(field).isNull()).as(field).isTrue());
        assertThat(verificationsOf(artist)).containsExactly("IDENTITY:null", "COPYRIGHT:DEMO");

        HttpResponse<String> sameFile = upload(port, bearer(artist), validUpload(lameMp3("mpeg1-stereo-60s")));
        assertThat(sameFile.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(sameFile.body()).path("code").asString()).isEqualTo("MUSIC_ALREADY_UPLOADED");
    }

    /** 본인이 보는 Trust Profile의 verifications를 "type:provider"로 편 것 */
    private List<String> verificationsOf(User owner) throws Exception {
        String body = mockMvc.perform(get("/api/v1/artists/{artistId}/trust-profile", owner.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JSON.readTree(body)
                .path("verifications")
                .valueStream()
                .map(item -> item.path("type").asString() + ":"
                        + (item.path("provider").isNull()
                                ? "null"
                                : item.path("provider").asString()))
                .toList();
    }

    /** 곡 쓰기 잠금을 거치지 않고 그 곡에 등록번호를 남긴다. */
    private void giveNumber(String song) {
        jdbcTemplate.update(
                "UPDATE music SET registration_number = ?, registration_matched_at = now(),"
                        + " registration_identity_verification_id = ?, registration_certificate_key = ?,"
                        + " registration_registry = 'DEMO' WHERE id = ?",
                NUMBER,
                verificationId,
                "private/rights-evidence/" + UUID.randomUUID(),
                UUID.fromString(song));
    }

    /** 등록부 조회는 트랜잭션과 잠금 밖이라, 그사이에 다른 쓰기가 끼어든다. */
    private void duringLookup(Runnable interference) {
        doAnswer(call -> {
                    interference.run();
                    return call.callRealMethod();
                })
                .when(registry)
                .lookup(any());
    }

    private User namedArtist(String email) {
        User user = newUser(UserRole.ARTIST, email);
        IdentityFixtures.recordMockVerification(jdbcTemplate, uuidV7Generator, user.getId(), HOLDER);
        return user;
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

    private void assertRejected(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo(code);
        assertThat(registrationRow(musicId)).containsEntry("registration_number", null);
        assertThat(store.puts).isEmpty();
    }

    private HttpResponse<String> submit(User caller, String song, MultipartFormPartsTomcatIntegrationTest.Body body)
            throws IOException, InterruptedException {
        return submitRegistration(port, bearer(caller), song, body);
    }

    private String uploadSong(User owner, String fixture) throws IOException, InterruptedException {
        HttpResponse<String> response = upload(port, bearer(owner), validUpload(lameMp3(fixture)));
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body()).path("musicId").asString();
    }

    private Map<String, Object> registrationRow(String song) {
        return jdbcTemplate.queryForMap("SELECT * FROM music WHERE id = ?", UUID.fromString(song));
    }
}
