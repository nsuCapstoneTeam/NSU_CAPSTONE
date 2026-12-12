package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.identity.domain.User;
import com.zaxxer.hikari.HikariDataSource;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** 검색 트랜잭션의 수명 상한 10초(14 게시판 API §13.4, §10 "검색의 수명 상한"). */
class BoardPostSearchLifetimeIntegrationTest extends BoardPostIntegrationTestBase {

    @MockitoSpyBean
    ArtistProfiles profiles;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private User reader;

    @BeforeEach
    void reader() {
        reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPost(reader, "FREE", "밴드 글", "본문");
    }

    @Test
    void 작성자_후보를_찾은_뒤_검색_트랜잭션의_transaction_timeout은_10초다() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        doAnswer(call -> {
                    Object result = call.callRealMethod();
                    seen.set(currentTransactionTimeout());
                    return result;
                })
                .when(profiles)
                .idsWithNameLike(any());

        search("밴드").andExpect(status().isOk());

        assertThat(seen.get()).isEqualTo("10s");
    }

    @Test
    void 검색어가_없는_목록_트랜잭션의_transaction_timeout은_0이다() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        doAnswer(call -> {
                    Object result = call.callRealMethod();
                    seen.set(currentTransactionTimeout());
                    return result;
                })
                .when(profiles)
                .findByArtistIds(any());

        listBoard(reader, "").andExpect(status().isOk());

        assertThat(seen.get()).isEqualTo("0");
    }

    @Test
    void 검색이_10초를_넘으면_500이고_끊긴_연결은_풀에_남지_않아_이어지는_요청은_200이다() throws Exception {
        stallAfterCandidates();

        search("밴드").andExpect(status().isInternalServerError());

        org.mockito.Mockito.reset(profiles);
        search("밴드").andExpect(status().isOk());
        listBoard(reader, "").andExpect(status().isOk());
    }

    @Test
    void 연결이_transaction_timeout_30초를_물려받아도_같은_검색이_10초에_500이다() throws Exception {
        jdbc.sql("ALTER ROLE CURRENT_USER SET transaction_timeout = '30s'").update();
        try {
            evictConnections();
            stallAfterCandidates();

            search("밴드").andExpect(status().isInternalServerError());
        } finally {
            org.mockito.Mockito.reset(profiles);
            jdbc.sql("ALTER ROLE CURRENT_USER RESET transaction_timeout").update();
            evictConnections();
        }
    }

    /** 작성자 후보를 찾은 뒤 12초 쉰다. 10초 상한이 걸려 있으면 그 사이에 DB가 연결을 끊는다. */
    private void stallAfterCandidates() {
        doAnswer(call -> {
                    Object result = call.callRealMethod();
                    // 문장마다 재는 statement_timeout(10초)이 걸리지 않게 3초씩 나눠 쉰다. 합이 수명 상한을 넘는다
                    for (int i = 0; i < 4; i++) {
                        jdbc.sql("SELECT pg_sleep(3)").query().singleRow();
                    }
                    return result;
                })
                .when(profiles)
                .idsWithNameLike(any());
    }

    private ResultActions search(String query) throws Exception {
        return mockMvc.perform(
                get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)));
    }

    private String currentTransactionTimeout() {
        return jdbc.sql("SELECT current_setting('transaction_timeout')")
                .query(String.class)
                .single();
    }

    /** 역할 설정은 새 연결에만 적용되므로, 앞뒤로 풀의 연결을 새로 만들게 한다. */
    private void evictConnections() {
        ((HikariDataSource) dataSource).getHikariPoolMXBean().softEvictConnections();
    }
}
