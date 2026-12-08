package com.nsu.capstone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.application.AuthTokenService;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.oauth.OAuthOpaqueValueService;
import com.nsu.capstone.identity.presentation.dto.LoginResponse;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.AuthTokenIssuer;
import com.nsu.capstone.identity.security.RefreshTokenStore;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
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
