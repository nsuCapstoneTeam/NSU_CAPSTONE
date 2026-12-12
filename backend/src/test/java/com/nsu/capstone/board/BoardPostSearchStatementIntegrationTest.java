package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** 검색 트랜잭션이 보내는 SQL 문장(14 게시판 API §13.4, §10 "검색의 SQL 문장"). */
@Import(StatementCountingConfiguration.class)
class BoardPostSearchStatementIntegrationTest extends BoardPostIntegrationTestBase {

    @Autowired
    StatementLog statementLog;

    private User reader;

    @BeforeEach
    void reader() {
        reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPost(reader, "FREE", "밴드 글", "본문");
    }

    @Test
    void 검색_트랜잭션의_첫_두_문장은_타이머를_끄고_수명_상한과_계획_설정을_거는_set_config다() throws Exception {
        search("밴드"); // 첫 요청에서만 생기는 준비 작업이 세는 값에 섞이지 않게 한 번 불러 둔다

        statementLog.clear();
        search("밴드");
        List<String> statements = statementLog.statements();

        assertThat(statements.get(0)).isEqualTo("SELECT set_config('transaction_timeout', ?, true)");
        assertThat(statements.get(1))
                .isEqualTo("SELECT set_config('transaction_timeout', ?, true), "
                        + "set_config('plan_cache_mode', 'force_custom_plan', true)");
    }

    private void search(String query) throws Exception {
        mockMvc.perform(get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)))
                .andExpect(status().isOk());
    }
}
