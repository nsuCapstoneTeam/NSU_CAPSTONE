package com.nsu.capstone.global.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.board.BoardPostIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import java.io.IOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;

/**
 * 게시글 검색어 q를 실제 Tomcat에 바이트 그대로 보낸다(14 게시판 API §13.4, §10 "검색어 검사"·"검색어 로그"). MockMvc는 Tomcat의
 * 퍼센트 디코딩과 보안 체인을 거치지 않는다. {@link RawHttp}를 쓰려고 이 패키지에 둔다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BoardPostSearchTomcatIntegrationTest extends BoardPostIntegrationTestBase {

    @LocalServerPort
    int port;

    @Autowired
    Environment environment;

    private LogCapture capture;

    @BeforeEach
    void startCapture() {
        capture = LogCapture.start(environment);
    }

    @AfterEach
    void stopCapture() {
        capture.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"q=", "q=%zz"})
    void 토큰_없이_보내면_검색어가_틀려도_401이다(String query) throws IOException {
        assertThat(send(query, null).status()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"q=%zz", "q=%ED%A0%80"})
    void 퍼센트_인코딩이나_UTF8이_틀린_검색어는_ProblemDetail_400이고_200_목록이_아니다(String query) throws IOException {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPost(reader, "FREE", "밴드 글", "본문");

        RawHttp.Response response = send(query, reader);

        assertThat(response.status()).as(response.raw()).isEqualTo(400);
        assertThat(response.body()).doesNotContain("\"items\"");
        assertThat(response.header("Content-Type")).isEqualTo("application/problem+json");
    }

    @Test
    void 표식이_든_검색어의_200과_101자_400은_어떤_로그_줄에도_표식을_남기지_않는다() throws IOException {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPost(reader, "FREE", "밴드 글", "본문");
        String marker = Sentinel.EMAIL.replace("@", "%40");

        RawHttp.Response found = send("q=" + marker, reader);
        RawHttp.Response tooLong = send("q=" + marker + "a".repeat(101), reader);

        assertThat(found.status()).as("양성 대조: 검색이 200이어야 한다").isEqualTo(200);
        assertThat(tooLong.status()).as("양성 대조: 101자 이상은 400이어야 한다").isEqualTo(400);
        assertThat(capture.loggersContaining(Sentinel.EMAIL)).as("표식이 든 줄의 로거").isEmpty();
        assertThat(capture.loggersContaining("sentinel-dup-7c1f"))
                .as("표식이 든 줄의 로거")
                .isEmpty();
    }

    private RawHttp.Response send(String query, User caller) throws IOException {
        String authorization = caller == null ? "" : "Authorization: " + bearer(caller) + "\r\n";
        return RawHttp.send(
                port,
                RawHttp.bytes("GET /api/v1/board-posts?" + query + " HTTP/1.1\r\nHost: localhost\r\n" + authorization
                        + "Connection: close\r\n\r\n"));
    }
}
