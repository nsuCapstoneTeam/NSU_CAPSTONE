package com.nsu.capstone.global.requestlimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 한도마다 실제 HTTP 요청으로 한도가 도는지 본다(ADR user_request_limit/00 시험 2~5). 통합 테스트의 기본 한도는 넉넉하므로, 이 클래스만 출시
 * 기본값의 숫자를 다시 적는다.
 */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.event-registration.capacity=5",
            "user-request-limit.budgets.event-registration.refill-every=PT3M",
            "user-request-limit.budgets.event-change.capacity=10",
            "user-request-limit.budgets.event-change.refill-every=PT1M",
            "user-request-limit.budgets.profile.capacity=10",
            "user-request-limit.budgets.profile.refill-every=PT2M",
            "user-request-limit.budgets.artist-schedule.capacity=20",
            "user-request-limit.budgets.artist-schedule.refill-every=PT30S",
            "user-request-limit.budgets.external-account.capacity=30",
            "user-request-limit.budgets.external-account.refill-every=PT20S",
            "user-request-limit.budgets.identity-verification.capacity=10",
            "user-request-limit.budgets.identity-verification.refill-every=PT6M",
            // 이 클래스는 Redis가 정상일 때의 셈을 본다. 느린 CI에서 명령 하나가 운영 기본 기한(250ms)을 넘기면 원장이 장애 동작으로 바뀐다.
            // 시계가 멈춰 있어 다시 볼 시각이 오지 않으므로, 남은 시험이 모두 장애 동작을 본다. 그래서 기한을 설정이 허용하는 가장 긴 값으로 둔다
            "user-request-limit.redis-connect-timeout=PT4S",
            "user-request-limit.redis-command-timeout=PT4S",
            "user-request-limit.redis-total-timeout=PT5S"
        })
class UserRequestLimitHttpIntegrationTest extends EventIntegrationTestBase {

    private static final String PROFILE_PATH = "/api/v1/me/event-partner-profile";
    private static final String ARTIST_PROFILE_PATH = "/api/v1/me/artist-profile";
    private static final String EXTERNAL_ACCOUNTS = "/api/v1/me/external-accounts";
    private static final String ARTIST_SCHEDULES = "/api/v1/me/artist-schedules";

    @Autowired
    private StringRedisTemplate redis;

    /** 프로필이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteProfiles() {
        jdbcTemplate.update("DELETE FROM event_partner_profiles");
        jdbcTemplate.update("DELETE FROM artist_profiles");
        jdbcTemplate.update("DELETE FROM artist_schedules");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 행사_등록은_연달아_5건을_받고_6번째는_429와_정확한_Retry_After다() throws Exception {
        for (int i = 0; i < 5; i++) {
            register(partner, validBody()).andExpect(status().isCreated());
        }

        register(partner, validBody())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "180"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
    }

    private ResultActions updateEvent(User caller, String eventId) throws Exception {
        return mockMvc.perform(put("/api/v1/events/" + eventId)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validBody())));
    }

    private ResultActions cancelEvent(User caller, String eventId) throws Exception {
        return mockMvc.perform(
                put("/api/v1/events/" + eventId + "/cancellation").header("Authorization", bearer(caller)));
    }

    private ResultActions deleteEvent(User caller, String eventId) throws Exception {
        return mockMvc.perform(delete("/api/v1/events/" + eventId).header("Authorization", bearer(caller)));
    }

    private ResultActions putEventPartnerProfile(User caller) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "김담당");
        body.put("organization", "남서울대학교 총학생회");
        body.put("bio", "매년 5월 대동제를 기획합니다.");
        body.put("eventTypes", List.of("UNIVERSITY_FESTIVAL", "CAMPUS_EVENT"));
        body.put("regionCodes", List.of("11", "44"));
        return mockMvc.perform(put(PROFILE_PATH)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions deleteEventPartnerProfile(User caller) throws Exception {
        return mockMvc.perform(delete(PROFILE_PATH).header("Authorization", bearer(caller)));
    }

    private ResultActions putArtistProfile(User caller) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "노을밴드");
        body.put("bio", "어쿠스틱 록 밴드입니다.");
        body.put("artistTypes", List.of("BAND"));
        body.put("genres", List.of("ROCK", "ACOUSTIC"));
        body.put("regionCodes", List.of("41", "11", "11680"));
        body.put("feeMin", 500000);
        body.put("feeMax", 1500000);
        return mockMvc.perform(put(ARTIST_PROFILE_PATH)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions deleteArtistProfile(User caller) throws Exception {
        return mockMvc.perform(delete(ARTIST_PROFILE_PATH).header("Authorization", bearer(caller)));
    }

    @Test
    void 아티스트_프로필_수정과_삭제는_PROFILE_한도를_나눠_쓰고_11번째는_429다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist-profile@example.com");
        for (int i = 0; i < 5; i++) {
            putArtistProfile(artist).andExpect(status().isOk());
        }
        for (int i = 0; i < 5; i++) {
            deleteArtistProfile(artist).andExpect(status().isNoContent());
        }

        putArtistProfile(artist)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"));
        deleteArtistProfile(artist)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"));
    }

    @FunctionalInterface
    private interface ExternalAccountCall {
        ResultActions run(User caller) throws Exception;
    }

    private ResultActions startExternalAuthorization(User caller) throws Exception {
        return mockMvc.perform(post(EXTERNAL_ACCOUNTS + "/authorizations")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("provider", "SPOTIFY"))));
    }

    private ResultActions connectExternalAccount(User caller) throws Exception {
        return mockMvc.perform(post(EXTERNAL_ACCOUNTS)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "provider", "YOUTUBE", "url", "https://open.spotify.com/artist/4Z8W4fKeB5YxbusRsdQVPb"))));
    }

    private ResultActions externalWorkCandidates(User caller) throws Exception {
        return mockMvc.perform(get(EXTERNAL_ACCOUNTS + "/" + UUID.randomUUID() + "/work-candidates")
                .header("Authorization", bearer(caller)));
    }

    private ResultActions chooseExternalWorks(User caller) throws Exception {
        return mockMvc.perform(put(EXTERNAL_ACCOUNTS + "/not-a-uuid/works")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("workIds", List.of()))));
    }

    private ResultActions disconnectExternalAccount(User caller) throws Exception {
        return mockMvc.perform(delete(EXTERNAL_ACCOUNTS + "/not-a-uuid").header("Authorization", bearer(caller)));
    }

    @Test
    void 외부_계정_5개_핸들러는_한도_하나를_나눠_쓰고_31번째는_429와_Retry_After_20이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "external-budget@example.com");
        List<ExternalAccountCall> calls = List.of(
                this::startExternalAuthorization,
                this::connectExternalAccount,
                this::externalWorkCandidates,
                this::chooseExternalWorks,
                this::disconnectExternalAccount);

        for (int i = 0; i < 30; i++) {
            calls.get(i % calls.size()).run(artist).andExpect(status().is(not(equalTo(429))));
        }

        for (ExternalAccountCall call : calls) {
            call.run(artist)
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().string("Retry-After", "20"))
                    .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        }
        // 조회 API(/artists/...)는 이 한도를 받지 않는다
        mockMvc.perform(get("/api/v1/artists/" + artist.getId() + "/external-accounts")
                        .header("Authorization", bearer(artist)))
                .andExpect(status().isOk());
    }

    @Test
    void ARTIST가_아닌_계정의_외부_계정_요청은_403이고_세지_않는다() throws Exception {
        for (int i = 0; i < 40; i++) {
            externalWorkCandidates(partner).andExpect(status().isForbidden());
            startExternalAuthorization(partner).andExpect(status().isForbidden());
        }

        assertThat(limitKeysOf(partner)).isEmpty();
    }

    @Test
    void 외부_계정_요청_가운데_깨진_JSON은_세지_않는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "external-broken-json@example.com");

        for (int i = 0; i < 40; i++) {
            mockMvc.perform(post(EXTERNAL_ACCOUNTS + "/authorizations")
                            .header("Authorization", bearer(artist))
                            .contentType(APPLICATION_JSON)
                            .content("{깨진 JSON"))
                    .andExpect(status().isBadRequest());
        }

        assertThat(limitKeysOf(artist)).isEmpty();
    }

    private Set<String> limitKeysOf(User user) {
        Set<String> keys = redis.keys("user-request-limit:*:" + user.getId());
        return keys == null ? Set.of() : keys;
    }

    @Test
    void 프레임워크가_거절한_요청은_세지_않는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        for (int i = 0; i < 10; i++) {
            register(artist, validBody()).andExpect(status().isForbidden());
        }
        putEventPartnerProfile(artist).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", bearer(partner))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(APPLICATION_JSON)
                        .content("{깨진 JSON"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/events")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validBody())))
                .andExpect(status().isUnauthorized());

        assertThat(limitKeysOf(artist)).isEmpty();
        assertThat(limitKeysOf(partner)).isEmpty();
    }

    private String scheduleBody(int dayOffset) throws Exception {
        String date = LocalDate.of(2026, 12, 1).plusDays(dayOffset).toString();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("startDate", date);
        item.put("startTime", "18:00");
        item.put("endDate", date);
        item.put("endTime", "19:00");
        item.put("status", "AVAILABLE");
        return objectMapper.writeValueAsString(Map.of("items", List.of(item)));
    }

    private ResultActions addSchedule(User caller, int dayOffset) throws Exception {
        return mockMvc.perform(post(ARTIST_SCHEDULES)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(scheduleBody(dayOffset)));
    }

    /** 일정 하나를 바꾸는 본문은 items 안의 한 건과 같은 모양이다. */
    private ResultActions replaceSchedule(User caller, String artistScheduleId) throws Exception {
        String item =
                objectMapper.readTree(scheduleBody(0)).path("items").get(0).toString();
        return mockMvc.perform(put(ARTIST_SCHEDULES + "/" + artistScheduleId)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(item));
    }

    private ResultActions deleteSchedule(User caller, String artistScheduleId) throws Exception {
        return mockMvc.perform(
                delete(ARTIST_SCHEDULES + "/" + artistScheduleId).header("Authorization", bearer(caller)));
    }

    @Test
    void 공연_가능_일정_추가_수정_삭제는_한도_하나를_나눠_쓰고_21번째는_429와_Retry_After_30이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist-schedule@example.com");
        for (int day = 0; day < 8; day++) {
            addSchedule(artist, day).andExpect(status().isCreated());
        }
        // 형식이 틀린 일정 ID의 400도 1회로 센다
        for (int i = 0; i < 6; i++) {
            replaceSchedule(artist, "not-a-uuid")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_ARTIST_SCHEDULE_ID"));
        }
        for (int i = 0; i < 6; i++) {
            deleteSchedule(artist, "not-a-uuid")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_ARTIST_SCHEDULE_ID"));
        }

        addSchedule(artist, 8)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        replaceSchedule(artist, "not-a-uuid")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"));
        deleteSchedule(artist, "not-a-uuid")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"));
        // 조회는 이 한도를 받지 않는다
        mockMvc.perform(get(ARTIST_SCHEDULES)
                        .queryParam("from", "2026-12-01")
                        .queryParam("to", "2026-12-31")
                        .header("Authorization", bearer(artist)))
                .andExpect(status().isOk());
    }

    @Test
    void 본문이_64KiB를_넘는_행사_등록은_413이고_한도를_쓰지_않는다() throws Exception {
        // 유효한 본문 앞에 공백을 채웠다. 상한이 없었다면 끝까지 읽혀 등록(201)과 한도 사용까지 가는 요청이다
        byte[] json = objectMapper.writeValueAsBytes(validBody());
        byte[] padded = new byte[64 * 1024 + 1];
        Arrays.fill(padded, (byte) ' ');
        System.arraycopy(json, 0, padded, padded.length - json.length, json.length);

        mockMvc.perform(post("/api/v1/events")
                        .header("Authorization", bearer(partner))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(APPLICATION_JSON)
                        .content(padded))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.code").value("REQUEST_BODY_TOO_LARGE"));

        assertThat(limitKeysOf(partner)).isEmpty();
    }

    @Test
    void 거절은_아무것도_쓰지_않아_시계가_가면_Retry_After가_그만큼_준다() throws Exception {
        for (int i = 0; i < 5; i++) {
            register(partner, validBody()).andExpect(status().isCreated());
        }
        for (int i = 0; i < 3; i++) {
            register(partner, validBody())
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().string("Retry-After", "180"));
        }

        clock.set(NOW.plusSeconds(60));

        register(partner, validBody())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"));
    }

    @Test
    void 같은_멱등_키_등록_8건을_동시에_보내면_429가_아닌_응답이_5건이고_행사는_1건이다() throws Exception {
        String key = UUID.randomUUID().toString();
        String authorization = bearer(partner);
        String body = objectMapper.writeValueAsString(validBody());

        List<Integer> statuses;
        try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(callers.submit(() -> mockMvc.perform(post("/api/v1/events")
                                .header("Authorization", authorization)
                                .header("Idempotency-Key", key)
                                .contentType(APPLICATION_JSON)
                                .content(body))
                        .andReturn()
                        .getResponse()
                        .getStatus()));
            }
            statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
        }

        assertThat(statuses).filteredOn(status -> status == 429).hasSize(3);
        assertThat(statuses)
                .filteredOn(status -> status == 201 || status == 200)
                .hasSize(5);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM events", Integer.class))
                .isEqualTo(1);
    }

    private ResultActions startIdentityVerification(User caller) throws Exception {
        return mockMvc.perform(
                post("/api/v1/me/identity-verification/attempts").header("Authorization", bearer(caller)));
    }

    private ResultActions completeIdentityVerification(User caller, String externalId) throws Exception {
        return mockMvc.perform(put("/api/v1/me/identity-verification/attempts/" + externalId + "/completion")
                .header("Authorization", bearer(caller)));
    }

    @Test
    void 실명_본인확인의_시작과_완료는_한도_하나를_나눠_쓰고_11번째는_429와_Retry_After_360이다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "identity-budget@example.com");
        for (int i = 0; i < 10; i++) {
            startIdentityVerification(artist).andExpect(status().isCreated());
        }

        startIdentityVerification(artist)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "360"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        completeIdentityVerification(artist, "0".repeat(32))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "360"));
    }

    @Test
    void EVENT_PARTNER_프로필_수정과_삭제는_한도_하나를_나눠_쓰고_11번째는_429다() throws Exception {
        for (int i = 0; i < 5; i++) {
            putEventPartnerProfile(partner).andExpect(status().isOk());
        }
        for (int i = 0; i < 5; i++) {
            deleteEventPartnerProfile(partner).andExpect(status().isNoContent());
        }

        putEventPartnerProfile(partner)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"));
        deleteEventPartnerProfile(partner)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"));
    }

    @Test
    void 행사_수정_취소_삭제는_한도_하나를_나눠_쓰고_형식이_틀린_eventId의_400도_1회로_센다() throws Exception {
        String malformed = "not-a-uuid";
        for (int i = 0; i < 4; i++) {
            updateEvent(partner, malformed)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
        }
        for (int i = 0; i < 3; i++) {
            cancelEvent(partner, malformed).andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 3; i++) {
            deleteEvent(partner, malformed).andExpect(status().isBadRequest());
        }

        updateEvent(partner, malformed)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
        cancelEvent(partner, malformed)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
        deleteEvent(partner, malformed)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
    }
}
