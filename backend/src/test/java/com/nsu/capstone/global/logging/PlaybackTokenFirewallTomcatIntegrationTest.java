package com.nsu.capstone.global.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 즉시 추천 재생 주소의 {@code Playback-Token}에 제어 문자가 든 요청(ADR recommendation_generation/04 P6, 02 §8.6).
 * MockMvc는 Tomcat과 보안 체인의 헤더 검사를 거치지 않아 실제 서버에 바이트 그대로 보낸다. {@link RawHttp}를 쓰려고 이 패키지에 둔다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlaybackTokenFirewallTomcatIntegrationTest extends EventIntegrationTestBase {

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    @Autowired
    StringRedisTemplate redis;

    private LogCapture capture;

    @BeforeEach
    void startCapture() {
        capture = LogCapture.start(environment);
    }

    @AfterEach
    void stopCapture() {
        capture.close();
    }

    @Test
    void U0085가_든_표는_400_VALIDATION_ERROR이고_역할_검사보다_먼저이며_한도와_로그에_표가_없다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "artist-for-token@example.com");

        for (User caller : new User[] {partner, artist}) {
            RawHttp.Response response = audioUrl(caller, Sentinel.EMAIL + (char) 0x85);

            assertThat(response.status())
                    .as("%s의 요청".formatted(caller.getRole()))
                    .isEqualTo(400);
            assertThat(response.body()).contains("VALIDATION_ERROR").doesNotContain(Sentinel.EMAIL);
            assertThat(redis.hasKey("user-request-limit:AUDIO_URL:" + caller.getId()))
                    .as("한도를 쓰지 않는다")
                    .isFalse();
        }
        assertThat(capture.loggersContaining(Sentinel.EMAIL))
                .as("표 원문이 든 줄의 로거")
                .isEmpty();
    }

    @Test
    void U0007이_든_표는_Tomcat이_400으로_거절한다() throws IOException {
        assertThat(audioUrl(partner, "token" + (char) 0x07).status()).isEqualTo(400);
    }

    private RawHttp.Response audioUrl(User caller, String token) throws IOException {
        return RawHttp.send(
                port,
                RawHttp.bytes("GET /api/v1/instant-recommendations/music/" + UUID.randomUUID()
                        + "/audio-url HTTP/1.1\r\nHost: localhost\r\nAuthorization: " + bearer(caller)
                        + "\r\nPlayback-Token: " + token + "\r\nConnection: close\r\n\r\n"));
    }
}
