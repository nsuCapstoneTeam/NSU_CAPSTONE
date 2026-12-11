package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.community.author.CommunityAuthors;
import com.nsu.capstone.identity.domain.User;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * 목록·상세는 요청 하나가 한 시점만 본다(14 게시판 API §13.3). 글을 읽은 뒤 작성자 이름을 읽기 전에 멈춘 사이에 다른
 * 트랜잭션이 이름을 바꾸고 커밋한다.
 */
class BoardPostReadSnapshotIntegrationTest extends BoardPostIntegrationTestBase {

    @MockitoSpyBean
    CommunityAuthors authors;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final CountDownLatch postsRead = new CountDownLatch(1);
    private final CountDownLatch resume = new CountDownLatch(1);

    private User reader;
    private User artist;
    private String postId;

    @BeforeEach
    void post() {
        reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        artist = eligibleArtist("artist@example.com", "옛 이름");
        insertPost(artist, "FREE", "제목", "본문");
        postId = jdbcTemplate.queryForObject("SELECT id::text FROM board_posts", String.class);
    }

    @AfterEach
    void stopExecutor() {
        resume.countDown();
        executor.shutdownNow();
    }

    @Test
    void 목록은_글을_읽은_뒤_커밋된_작성자_이름_변경을_보지_않는다() throws Exception {
        pauseBeforeAuthorNames();

        Future<MvcResult> list = executor.submit(() -> listBoard(reader, "").andReturn());
        assertThat(postsRead.await(5, TimeUnit.SECONDS))
                .as("목록 요청이 글을 읽은 채 멈춘다")
                .isTrue();
        giveArtistProfile(artist, "새 이름");
        resume.countDown();

        assertThat(json(list.get(10, TimeUnit.SECONDS))
                        .get("items")
                        .get(0)
                        .get("author")
                        .get("name")
                        .asString())
                .isEqualTo("옛 이름");
    }

    @Test
    void 상세는_글을_읽은_뒤_커밋된_작성자_이름_변경을_보지_않는다() throws Exception {
        pauseBeforeAuthorNames();

        Future<MvcResult> detail =
                executor.submit(() -> getBoard(reader, postId).andReturn());
        assertThat(postsRead.await(5, TimeUnit.SECONDS))
                .as("상세 요청이 글을 읽은 채 멈춘다")
                .isTrue();
        giveArtistProfile(artist, "새 이름");
        resume.countDown();

        assertThat(json(detail.get(10, TimeUnit.SECONDS))
                        .get("author")
                        .get("name")
                        .asString())
                .isEqualTo("옛 이름");
    }

    /**
     * 작성자 이름을 읽기 직전에 {@link #resume}이 열릴 때까지 멈춘다. 그 전에 글을 읽어 스냅샷은 이미 잡혀 있다. 트랜잭션
     * 프록시를 거치지 않고 스파이에 직접 걸어야 MANDATORY 검사 없이 스텁을 만든다.
     */
    private void pauseBeforeAuthorNames() {
        doAnswer(invocation -> {
                    postsRead.countDown();
                    assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                    return invocation.callRealMethod();
                })
                .when(AopTestUtils.<CommunityAuthors>getUltimateTargetObject(authors))
                .displayOf(any());
    }

    private JsonNode json(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
