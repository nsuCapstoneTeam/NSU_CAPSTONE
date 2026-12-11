package com.nsu.capstone.event;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.TestcontainersConfiguration;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.JwtAccessTokenService;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, EventIntegrationTestBase.MutableClockConfig.class})
// 계정별 요청 한도(NSU-100)는 통합 테스트에서 넉넉하게 둔다. 한도를 확인하는 테스트만 실제 숫자를 다시 적는다
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.event-registration.capacity=1000",
            "user-request-limit.budgets.event-registration.refill-every=PT1S",
            "user-request-limit.budgets.event-change.capacity=1000",
            "user-request-limit.budgets.event-change.refill-every=PT1S",
            "user-request-limit.budgets.profile.capacity=1000",
            "user-request-limit.budgets.profile.refill-every=PT1S",
            "user-request-limit.budgets.artist-schedule.capacity=1000",
            "user-request-limit.budgets.artist-schedule.refill-every=PT1S",
            "user-request-limit.budgets.external-account.capacity=1000",
            "user-request-limit.budgets.external-account.refill-every=PT1S",
            "user-request-limit.budgets.identity-verification.capacity=1000",
            "user-request-limit.budgets.identity-verification.refill-every=PT1S"
        })
public abstract class EventIntegrationTestBase {

    /** 테스트의 '지금' 기본값: 2026-10-18 10:00 (Asia/Seoul) */
    protected static final Instant NOW = Instant.parse("2026-10-18T01:00:00Z");

    /** 시각을 옮길 수 있는 테스트용 시계. 토큰 발급·검증도 같은 시계를 쓴다. */
    public static class MutableClock extends Clock {
        private volatile Instant instant = NOW;

        public void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class MutableClockConfig {
        @Bean
        @Primary
        public MutableClock mutableClock() {
            return new MutableClock();
        }
    }

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected UserRepository userRepository;

    @Autowired
    protected UuidV7Generator uuidV7Generator;

    @Autowired
    protected JwtAccessTokenService jwtAccessTokenService;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate requestLimitRedis;

    protected User partner;

    @BeforeEach
    void setUp() {
        clock.set(NOW);
        // 계정별 요청 한도 키와 추천 생성 잠금이 다른 테스트로 넘어가지 않게 지운다
        deleteRedisKeys("user-request-limit:*");
        deleteRedisKeys("recommendation-lock:*");
        // 추천 결과가 events와 users를 참조하므로 먼저 지운다(곡 행, 머리 행 순서)
        jdbcTemplate.update("DELETE FROM audio_url_issuances");
        jdbcTemplate.update("DELETE FROM recommendation_result_items");
        jdbcTemplate.update("DELETE FROM recommendation_results");
        // 곡이 users를 참조하고 추천 곡 행이 곡을 참조하므로, 곡 행 뒤 users 앞에서 지운다
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM events");
        jdbcTemplate.update("DELETE FROM oauth_accounts");
        // 프로필이 users를 참조하므로, 다른 테스트가 남긴 행이 있어도 users를 지울 수 있게 먼저 지운다
        jdbcTemplate.update("DELETE FROM event_partner_profiles");
        jdbcTemplate.update("DELETE FROM artist_profiles");
        jdbcTemplate.update("DELETE FROM artist_schedules");
        jdbcTemplate.update("DELETE FROM performance_video_links");
        userRepository.deleteAll();
        partner = newUser(UserRole.EVENT_PARTNER, "partner@example.com");
    }

    private void deleteRedisKeys(String pattern) {
        Set<String> keys = requestLimitRedis.keys(pattern);
        if (keys != null && !keys.isEmpty()) {
            requestLimitRedis.delete(keys);
        }
    }

    protected User newUser(UserRole role, String email) {
        UUID id = uuidV7Generator.generate();
        return userRepository.saveAndFlush(
                role == UserRole.ARTIST
                        ? User.createArtist(id, email, "hash", "01011112222")
                        : User.createEventPartner(id, email, "hash", "01011112222"));
    }

    protected String bearer(User user) {
        return "Bearer "
                + jwtAccessTokenService.issue(user.getId(), user.getRole()).value();
    }

    /** 03 §10.1의 예시 본문. 시작은 지금(10-18 10:00)보다 뒤다. */
    protected Map<String, Object> validBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "2026 가을 축제 1일차 밴드 공연");
        body.put("eventType", "UNIVERSITY_FESTIVAL");
        body.put("startDate", "2026-11-06");
        body.put("startTime", "18:00");
        body.put("endDate", "2026-11-06");
        body.put("endTime", "19:00");
        body.put("performanceMinutes", 40);
        body.put("venue", "대운동장 특설 무대");
        body.put("regionCode", "11680");
        body.put("artistType", "BAND");
        body.put("genres", List.of("ROCK", "POP"));
        body.put("mood", "ENERGETIC");
        body.put("tempo", "FAST");
        body.put("vocal", "WITH_VOCALS");
        body.put("budgetMin", 300000);
        body.put("budgetMax", 500000);
        body.put("expectedAudience", 800);
        body.put("description", "축제 첫날 저녁 무대를 여는 밴드 공연이에요.");
        body.put("visibility", "PUBLIC");
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("rehearsal", "공연 2시간 전 30분");
        details.put("stageSize", "8m × 6m");
        details.put("isPaProvided", true);
        details.put("microphones", "무선 2개, 유선 4개");
        details.put("instruments", "드럼 세트, 베이스 앰프");
        details.put("isWaitingRoomProvided", true);
        details.put("isMealProvided", true);
        details.put("isTransportationFeeProvided", false);
        details.put("isAccommodationProvided", null);
        details.put("otherConditions", null);
        body.put("details", details);
        return body;
    }

    /** 요청마다 새 멱등 키를 붙여 등록한다. */
    protected ResultActions register(User caller, Map<String, Object> body) throws Exception {
        return register(caller, body, UUID.randomUUID().toString());
    }

    protected ResultActions register(User caller, Map<String, Object> body, String idempotencyKey) throws Exception {
        return mockMvc.perform(post("/api/v1/events")
                .header("Authorization", bearer(caller))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    /** 멱등 키 헤더 없이 등록한다. */
    protected ResultActions registerWithoutKey(User caller, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/events")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    protected String registeredId(Map<String, Object> body) throws Exception {
        String json = register(partner, body)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(json).get("id").asString();
    }
}
