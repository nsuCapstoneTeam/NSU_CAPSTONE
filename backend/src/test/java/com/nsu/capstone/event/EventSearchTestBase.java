package com.nsu.capstone.event;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** 행사 찾기(15 행사 찾기 API) 통합 테스트의 공통 준비. 아티스트와 행사는 03 §4의 예시를 따른다. */
// 찾기 API는 공개 스위치(15 §1)를 켠 서버에서만 열린다. 이 값을 쓰는 테스트는 컨텍스트를 함께 쓴다
@TestPropertySource(properties = "event.search.enabled=true")
abstract class EventSearchTestBase extends EventIntegrationTestBase {

    /** 본인확인 행은 users를 참조한다. 다음 테스트의 준비가 users를 지울 수 있게 여기서 지운다. */
    @AfterEach
    void deleteIdentityRows() {
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    /** 03 §4 예시의 PRIVATE 결혼식: 강남구, BALLAD·ACOUSTIC, 예산 500,000~1,000,000원, 12:00~13:00. */
    Map<String, Object> weddingOn(String date) {
        Map<String, Object> body = startingAt(date, "12:00");
        body.put("eventType", "WEDDING");
        body.put("artistType", null);
        body.put("genres", List.of("BALLAD", "ACOUSTIC"));
        body.put("budgetMin", 500000);
        body.put("budgetMax", 1000000);
        body.put("visibility", "PRIVATE");
        return body;
    }

    /** 본인확인을 마치고 03 §4의 기준 프로필을 가진 아티스트. 일정은 넣지 않는다. */
    User verifiedArtist(String email) throws Exception {
        User artist = newUser(UserRole.ARTIST, email);
        saveProfile(artist, new Profile());
        verifyIdentity(artist);
        return artist;
    }

    /** 03 §4의 기준 프로필. 바꿀 값만 바꾼다. */
    static class Profile {
        List<String> artistTypes = List.of("SOLO");
        List<String> genres = List.of("BALLAD");
        List<String> regionCodes = List.of("11");
        long feeMin = 300000;
        long feeMax = 800000;

        Profile genres(String... values) {
            genres = List.of(values);
            return this;
        }

        Profile regions(String... values) {
            regionCodes = List.of(values);
            return this;
        }

        Profile fee(long min, long max) {
            feeMin = min;
            feeMax = max;
            return this;
        }

        Profile artistTypes(String... values) {
            artistTypes = List.of(values);
            return this;
        }
    }

    void saveProfile(User artist, Profile profile) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "가수");
        body.put("bio", null);
        body.put("artistTypes", profile.artistTypes);
        body.put("genres", profile.genres);
        body.put("regionCodes", profile.regionCodes);
        body.put("feeMin", profile.feeMin);
        body.put("feeMax", profile.feeMax);
        mockMvc.perform(put("/api/v1/me/artist-profile")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    /** `date`의 `from`~`to`(Asia/Seoul) 일정 한 건. */
    void addSchedule(User artist, String date, String from, String to, String scheduleStatus) {
        jdbcTemplate.update(
                "INSERT INTO artist_schedules (id, user_id, start_at, end_at, status, title) "
                        + "VALUES (?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), ?, NULL)",
                uuidV7Generator.generate(),
                artist.getId(),
                date + " " + from + ":00+09",
                date + " " + to + ":00+09",
                scheduleStatus);
    }

    void verifyIdentity(User artist) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update(
                "INSERT INTO identity_verification_attempts "
                        + "(id, user_id, status, rejection_reason, created_at, expires_at, closed_at) "
                        + "VALUES (?, ?, 'VERIFIED', NULL, now(), now() + interval '15 minutes', now())",
                attemptId,
                artist.getId());
        jdbcTemplate.update(
                "INSERT INTO identity_verifications "
                        + "(id, user_id, attempt_id, source, mock_name_ciphertext, verified_at) "
                        + "VALUES (?, ?, ?, 'SANDBOX', NULL, now())",
                uuidV7Generator.generate(),
                artist.getId(),
                attemptId);
    }

    /** {@code date} {@code time}(Asia/Seoul)에 시작해 한 시간 뒤 끝나는 {@link #validBody()}. */
    Map<String, Object> startingAt(String date, String time) {
        LocalDateTime start = LocalDateTime.parse(date + "T" + time);
        LocalDateTime end = start.plusHours(1);
        Map<String, Object> body = validBody();
        body.put("startDate", date);
        body.put("startTime", time);
        body.put("endDate", end.toLocalDate().toString());
        body.put("endTime", end.format(DateTimeFormatter.ofPattern("HH:mm")));
        return body;
    }

    /** {@code query}는 {@code 이름=값} 쌍을 차례로 적는다. 같은 이름을 두 번 적으면 반복 파라미터다. */
    ResultActions search(User viewer, String... query) throws Exception {
        return perform("/api/v1/events", viewer, query);
    }

    ResultActions perform(String path, User viewer, String... query) throws Exception {
        MockHttpServletRequestBuilder request = get(path).header("Authorization", bearer(viewer));
        for (String pair : query) {
            int split = pair.indexOf('=');
            request.param(pair.substring(0, split), pair.substring(split + 1));
        }
        return mockMvc.perform(request);
    }

    JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** 성공한 행사 찾기 응답의 행사 id를 순서대로 읽는다. */
    List<String> foundIds(User viewer, String... query) throws Exception {
        List<String> ids = new ArrayList<>();
        json(search(viewer, query).andExpect(status().isOk()))
                .path("items")
                .forEach(item -> ids.add(item.path("id").asString()));
        return ids;
    }
}
