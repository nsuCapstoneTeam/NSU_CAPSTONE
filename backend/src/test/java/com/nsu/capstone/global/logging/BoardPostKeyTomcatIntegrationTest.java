package com.nsu.capstone.global.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.board.BoardPostIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

/**
 * 게시글 작성의 {@code Idempotency-Key}에 제어 문자가 든 요청(14 게시판 API §7.1·§10). MockMvc는 Tomcat과 보안 체인의 헤더
 * 검사를 거치지 않아 실제 서버에 바이트 그대로 보낸다. {@link RawHttp}를 쓰려고 이 패키지에 둔다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.board-post.capacity=1",
            "user-request-limit.budgets.board-post.refill-every=PT2M"
        })
class BoardPostKeyTomcatIntegrationTest extends BoardPostIntegrationTestBase {

    @LocalServerPort
    int port;

    @Test
    void U0085가_든_키는_400_VALIDATION_ERROR이고_행과_요청_한도를_쓰지_않는다() throws IOException {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");

        for (int i = 0; i < 3; i++) {
            RawHttp.Response rejected = create(writer, UUID.randomUUID().toString() + (char) 0x85);

            assertThat(rejected.status()).isEqualTo(400);
            assertThat(rejected.body()).contains("VALIDATION_ERROR");
        }
        assertThat(postCount()).isZero();
        assertThat(create(writer, UUID.randomUUID().toString()).status()).isEqualTo(201);
    }

    @Test
    void U0007이_든_키는_Tomcat이_400으로_거절한다() throws IOException {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");

        assertThat(create(writer, UUID.randomUUID().toString() + (char) 0x07).status())
                .isEqualTo(400);
        assertThat(postCount()).isZero();
    }

    private RawHttp.Response create(User caller, String key) throws IOException {
        String body = "{\"category\":\"FREE\",\"title\":\"t\",\"body\":\"b\"}";
        return RawHttp.send(
                port,
                RawHttp.bytes("POST /api/v1/board-posts HTTP/1.1\r\nHost: localhost\r\nAuthorization: " + bearer(caller)
                        + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length()
                        + "\r\nIdempotency-Key: " + key + "\r\nConnection: close\r\n\r\n" + body));
    }
}
