package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.event.application.EventAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** 목록은 요청 하나가 한 시점만 본다(10 행사 댓글 API §8.2). 행사를 읽은 직후 멈춘 사이에 다른 트랜잭션이 커밋한다. */
class CommentListSnapshotIntegrationTest extends CommentIntegrationTestBase {

    private static final String NEWER_ID = "0192f3a4-0000-7000-8000-0000000000aa";

    @MockitoSpyBean
    EventAccess eventAccess;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final CountDownLatch loaded = new CountDownLatch(1);
    private final CountDownLatch resume = new CountDownLatch(1);

    @Test
    void 스레드_목록은_행사를_읽은_뒤_커밋된_새_댓글을_보지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        createdId(postComment(partner, eventId, "먼저"));
        pauseAfterEventLoad();

        Future<MvcResult> list =
                executor.submit(() -> getThreads(partner, eventId).andReturn());
        assertThat(loaded.await(5, TimeUnit.SECONDS)).as("목록 요청이 행사를 읽은 채 멈춘다").isTrue();
        insertRoot(NEWER_ID, eventId, partner, "나중", NOW.plusSeconds(60));
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);
        resume.countDown();

        assertThat(bodies(list.get(10, TimeUnit.SECONDS))).containsExactly("먼저");
    }

    @Test
    void 답글_목록은_부모를_읽은_뒤_커밋된_새_답글을_보지_않는다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();
        String rootId = createdId(postComment(partner, eventId, "본문"));
        createdId(postReply(partner, rootId, "먼저"));
        pauseAfterEventLoad();

        Future<MvcResult> list =
                executor.submit(() -> getReplies(partner, rootId).andReturn());
        assertThat(loaded.await(5, TimeUnit.SECONDS))
                .as("목록 요청이 부모와 행사를 읽은 채 멈춘다")
                .isTrue();
        insertReply(NEWER_ID, eventId, rootId, partner, "나중", NOW.plusSeconds(60));
        jdbcTemplate.update("UPDATE events SET visibility = 'PRIVATE' WHERE id = ?::uuid", eventId);
        resume.countDown();

        assertThat(bodies(list.get(10, TimeUnit.SECONDS))).containsExactly("먼저");
    }

    /** 행사를 읽은 직후 {@link #resume}이 열릴 때까지 멈춘다. 그 전에 스냅샷은 이미 잡혀 있다. */
    private void pauseAfterEventLoad() {
        doAnswer(invocation -> {
                    Object event = invocation.callRealMethod();
                    loaded.countDown();
                    assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                    return event;
                })
                .when(eventAccess)
                .load(any(), any(), any());
    }

    private List<String> bodies(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        List<String> bodies = new ArrayList<>();
        for (JsonNode item :
                objectMapper.readTree(result.getResponse().getContentAsString()).get("items")) {
            bodies.add(item.get("body").asString());
        }
        return bodies;
    }
}
