package com.nsu.capstone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistOAuthSignupService;
import com.nsu.capstone.identity.application.AuthTokenService;
import com.nsu.capstone.identity.application.OAuthResultService;
import com.nsu.capstone.identity.domain.OAuthProvider;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.oauth.OAuthBindingCookie;
import com.nsu.capstone.identity.oauth.OAuthOpaqueValueService;
import com.nsu.capstone.identity.oauth.OAuthRedisKeys;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import com.nsu.capstone.identity.oauth.OAuthSignupSession;
import com.nsu.capstone.identity.oauth.OAuthSignupSessionStore;
import com.nsu.capstone.identity.presentation.dto.LoginResponse;
import com.nsu.capstone.identity.presentation.dto.OAuthResultResponse;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.AuthTokenIssuer;
import com.nsu.capstone.identity.security.RefreshTokenStore;
import com.nsu.capstone.identity.signup.SignupSessionFixtures;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.http.Cookie;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * DB 연결을 기다리다 실패한 요청을 다시 보내면 성공한다(NSU-228, ADR db_timeouts/02). 운영 설정 그대로 풀을 채우므로 이 클래스에서는
 * {@code connection-timeout}을 덮지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ConnectionWaitRetryIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    DataSource dataSource;

    @MockitoSpyBean
    UserRepository userRepository;

    @Autowired
    UuidV7Generator uuidV7Generator;

    @Autowired
    AuthTokenIssuer tokenIssuer;

    @Autowired
    OAuthOpaqueValueService opaqueValueService;

    @Autowired
    StringRedisTemplate redisTemplate;

    @Autowired
    AuthTokenService authTokenService;

    @Autowired
    OAuthResultStore resultStore;

    @Autowired
    OAuthBindingCookie bindingCookie;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    OAuthResultService resultService;

    @MockitoSpyBean
    OAuthSignupSessionStore signupSessionStore;

    @Autowired
    ArtistOAuthSignupService signupService;

    private static final String NONCE = "binding-nonce";

    private final List<Connection> held = new ArrayList<>();

    @AfterEach
    void releaseConnections() throws SQLException {
        for (Connection connection : held) {
            connection.close();
        }
        held.clear();
    }

    @Test
    void refreshThatCannotGetAConnectionKeepsTheTokenForARetry() throws Exception {
        String token = refreshTokenFor(activeArtist());
        exhaustPool();

        // 상태 코드는 NSU-226이 503으로 바꾼다. 여기서 고정하는 것은 서버 오류라는 것뿐이다
        refresh(token).andExpect(status().is5xxServerError());

        assertThat(redisTemplate.hasKey(storedKey(token))).isTrue();
        releaseConnections();
        refresh(token).andExpect(status().isOk());
        refresh(token).andExpect(status().isUnauthorized());
    }

    @Test
    void unreadableStoredTokenIsRejectedAndDeleted() throws Exception {
        String token = "unreadable-" + UUID.randomUUID();
        redisTemplate.opsForValue().set(storedKey(token), "broken", Duration.ofMinutes(5));

        refresh(token).andExpect(status().isUnauthorized());

        assertThat(redisTemplate.hasKey(storedKey(token))).isFalse();
    }

    @Test
    void logoutDuringTheUserLookupStopsTheRefresh() throws Exception {
        User user = activeArtist();
        String token = refreshTokenFor(user);
        duringUserLookup(user, () -> authTokenService.logout(token));
        Set<String> before = refreshKeys();

        refresh(token).andExpect(status().isUnauthorized());

        before.remove(storedKey(token));
        assertThat(refreshKeys()).isEqualTo(before);
    }

    @Test
    void onlyOneOfTwoRefreshesWithTheSameTokenSucceeds() throws Exception {
        User user = activeArtist();
        String token = refreshTokenFor(user);
        AtomicReference<LoginResponse> other = new AtomicReference<>();
        duringUserLookup(user, () -> other.set(authTokenService.refresh(token)));

        refresh(token).andExpect(status().isUnauthorized());

        assertThat(other.get()).isNotNull();
    }

    /** 사용자를 처음 조회하는 순간에 다른 요청을 끝낸다. */
    private void duringUserLookup(User user, Runnable other) {
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(invocation -> {
                    if (first.getAndSet(false)) {
                        other.run();
                    }
                    return Optional.of(user);
                })
                .when(userRepository)
                .findById(user.getId());
    }

    private Set<String> refreshKeys() {
        return new HashSet<>(redisTemplate.keys("auth:refresh:*"));
    }

    @Test
    void resultExchangeThatCannotGetAConnectionKeepsTheResultForARetry() throws Exception {
        String code = loginResultFor(activeArtist());
        exhaustPool();

        exchange(code, NONCE).andExpect(status().is5xxServerError());

        assertThat(redisTemplate.hasKey(resultKey(code))).isTrue();
        releaseConnections();
        exchange(code, NONCE).andExpect(status().isOk());
        exchange(code, NONCE).andExpect(status().isBadRequest());
    }

    @Test
    void resultOfAMissingOrInactiveAccountIsRejectedAndDiscarded() throws Exception {
        User user = activeArtist();
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", user.getId());
        for (UUID userId : List.of(user.getId(), UUID.randomUUID())) {
            String code = resultStore.saveLogin(userId, opaqueValueService.digest(NONCE));

            exchange(code, NONCE).andExpect(status().isBadRequest());

            assertThat(redisTemplate.hasKey(resultKey(code))).isFalse();
        }
    }

    @Test
    void signupResultExchangeWhoseSessionLookupFailsKeepsTheResultForARetry() throws Exception {
        String sessionId = "wait-" + UUID.randomUUID();
        signupSessionStore.save(new OAuthSignupSession(
                sessionId, OAuthProvider.GOOGLE, sessionId, sessionId + "@example.com", true, Instant.now()));
        String code = resultStore.saveSignupRequired(sessionId, opaqueValueService.digest(NONCE));
        doThrow(new IllegalStateException("조회 실패"))
                .doCallRealMethod()
                .when(signupSessionStore)
                .findById(sessionId);

        exchange(code, NONCE).andExpect(status().is5xxServerError());

        assertThat(redisTemplate.hasKey(resultKey(code))).isTrue();
        exchange(code, NONCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SIGNUP_REQUIRED"));
        exchange(code, NONCE).andExpect(status().isBadRequest());
    }

    @Test
    void resultOfAMissingSignupSessionIsRejectedAndDiscarded() throws Exception {
        String code = resultStore.saveSignupRequired("no-such-session", opaqueValueService.digest(NONCE));

        exchange(code, NONCE).andExpect(status().isBadRequest());

        assertThat(redisTemplate.hasKey(resultKey(code))).isFalse();
    }

    @Test
    void mismatchedBindingDiscardsTheResultWithoutLookingUpTheAccount() throws Exception {
        User user = activeArtist();
        String code = loginResultFor(user);

        exchange(code, "other-nonce").andExpect(status().isBadRequest());

        verify(userRepository, never()).findById(user.getId());
        exchange(code, NONCE).andExpect(status().isBadRequest());
    }

    @Test
    void errorAndSignupRequiredResultsAreExchangedOnlyOnce() throws Exception {
        String sessionId = "wait-" + UUID.randomUUID();
        signupSessionStore.save(new OAuthSignupSession(
                sessionId, OAuthProvider.GOOGLE, sessionId, sessionId + "@example.com", true, Instant.now()));
        String signupCode = resultStore.saveSignupRequired(sessionId, opaqueValueService.digest(NONCE));
        String errorCode = resultStore.saveError(ErrorCode.EMAIL_ALREADY_EXISTS, opaqueValueService.digest(NONCE));

        exchange(signupCode, NONCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SIGNUP_REQUIRED"));
        exchange(errorCode, NONCE).andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));

        exchange(signupCode, NONCE).andExpect(jsonPath("$.code").value("OAUTH_RESULT_INVALID"));
        exchange(errorCode, NONCE).andExpect(jsonPath("$.code").value("OAUTH_RESULT_INVALID"));
    }

    @Test
    void onlyOneOfTwoExchangesOfTheSameCodeSucceeds() throws Exception {
        User user = activeArtist();
        String code = loginResultFor(user);
        AtomicReference<OAuthResultResponse> other = new AtomicReference<>();
        duringUserLookup(user, () -> other.set(resultService.exchange(code, NONCE)));

        exchange(code, NONCE).andExpect(jsonPath("$.code").value("OAUTH_RESULT_INVALID"));

        assertThat(other.get()).isNotNull();
    }

    @Test
    void mismatchedRequestDuringTheAccountLookupFailsBothWithoutIssuingTokens() throws Exception {
        User user = activeArtist();
        String code = loginResultFor(user);
        AtomicReference<Throwable> other = new AtomicReference<>();
        duringUserLookup(user, () -> other.set(catchThrowable(() -> resultService.exchange(code, "other-nonce"))));
        Set<String> before = refreshKeys();

        exchange(code, NONCE).andExpect(jsonPath("$.code").value("OAUTH_RESULT_INVALID"));

        assertThat(other.get())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        thrown -> assertThat(thrown.getErrorCode()).isEqualTo(ErrorCode.OAUTH_RESULT_INVALID));
        assertThat(refreshKeys()).isEqualTo(before);
    }

    @Test
    void signupThatCannotStartItsTransactionReleasesTheClaimForARetry() throws Exception {
        String sessionId = readyToSignUp();
        exhaustPool();

        signup(sessionId).andExpect(status().is5xxServerError());

        assertThat(redisTemplate.hasKey(OAuthRedisKeys.signupSession(sessionId) + ":claim"))
                .isFalse();
        releaseConnections();
        signup(sessionId).andExpect(status().isCreated());
    }

    private String readyToSignUp() {
        String sessionId = "wait-" + UUID.randomUUID();
        signupSessionStore.save(new OAuthSignupSession(
                sessionId, OAuthProvider.GOOGLE, sessionId, sessionId + "@example.com", true, Instant.now()));
        signupService.prepare(sessionId, "01012345678", null, SignupTestTerms.agreements(), "127.0.0.1");
        SignupSessionFixtures.markAllVerified(redisTemplate, sessionId);
        return sessionId;
    }

    private ResultActions signup(String sessionId) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/signup/artist/oauth")
                .contentType(APPLICATION_JSON)
                .content("{\"oauthSignupSessionId\":\"" + sessionId + "\"}"));
    }

    private String loginResultFor(User user) {
        return resultStore.saveLogin(user.getId(), opaqueValueService.digest(NONCE));
    }

    private String resultKey(String code) {
        return OAuthRedisKeys.result(opaqueValueService.digest(code));
    }

    private ResultActions exchange(String code, String nonce) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/oauth/result")
                .cookie(new Cookie(bindingCookie.name(), nonce))
                .contentType(APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}"));
    }

    private void exhaustPool() throws SQLException {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        for (int i = 0; i < size; i++) {
            held.add(dataSource.getConnection());
        }
    }

    private User activeArtist() {
        return userRepository.saveAndFlush(User.createArtist(
                uuidV7Generator.generate(), "wait-" + UUID.randomUUID() + "@example.com", null, "01012345678"));
    }

    private String refreshTokenFor(User user) {
        return tokenIssuer.issue(user.getId(), user.getRole()).refreshToken().value();
    }

    private String storedKey(String refreshToken) {
        return RefreshTokenStore.key(opaqueValueService.digest(refreshToken));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh")
                .contentType(APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + refreshToken + "\"}"));
    }
}
