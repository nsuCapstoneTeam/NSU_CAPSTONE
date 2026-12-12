package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
        // 인증 바로 뒤의 탈퇴 계정 확인(ADR authentication/02 D3)이 users 조회 한 문장을 먼저 보낸다
        List<String> statements = statementLog.statements().stream()
                .filter(statement -> !statement.contains("FROM users WHERE id = ?"))
                .toList();

        assertThat(statements.get(0)).isEqualTo("SELECT set_config('transaction_timeout', ?, true)");
        assertThat(statements.get(1))
                .isEqualTo("SELECT set_config('transaction_timeout', ?, true), "
                        + "set_config('plan_cache_mode', 'force_custom_plan', true)");
    }

    @Test
    void 검색어가_없는_목록은_set_config를_보내지_않는다() throws Exception {
        listBoard(reader, "").andExpect(status().isOk());

        statementLog.clear();
        listBoard(reader, "").andExpect(status().isOk());

        assertThat(statementLog.countContaining("set_config")).isZero();
    }

    @Test
    void 검색의_글_문장에서_검색_조건을_빼면_같은_분류와_쪽의_목록_글_문장과_글자까지_같다() throws Exception {
        String condition = " AND (title ILIKE ? OR body ILIKE ? OR author_id = ANY(?))";
        for (String category : List.of("", "RECRUITMENT", "FREE")) {
            String categoryQuery = category.isEmpty() ? "" : "category=" + category;
            listBoard(reader, categoryQuery).andExpect(status().isOk());
            statementLog.clear();
            listBoard(reader, categoryQuery).andExpect(status().isOk());
            String listSql = postStatement();

            statementLog.clear();
            var request = get("/api/v1/board-posts").queryParam("q", "밴드").header("Authorization", bearer(reader));
            if (!category.isEmpty()) {
                request = request.queryParam("category", category);
            }
            mockMvc.perform(request).andExpect(status().isOk());
            String searchSql = postStatement();

            assertThat(searchSql).as("분류 '" + category + "'").contains(condition);
            assertThat(searchSql.replace(condition, ""))
                    .as("분류 '" + category + "'")
                    .isEqualTo(listSql);
        }
    }

    @Test
    void 다음_쪽의_검색_글_문장도_검색_조건만_빼면_같은_커서의_목록_글_문장과_글자까지_같다() throws Exception {
        insertPost(reader, "FREE", "밴드 글 둘", "본문");
        String condition = " AND (title ILIKE ? OR body ILIKE ? OR author_id = ANY(?))";
        String cursor = objectMapper
                .readTree(listBoard(reader, "size=1")
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("nextCursor")
                .asString();
        listBoard(reader, "size=1&cursor=" + cursor).andExpect(status().isOk());
        statementLog.clear();
        listBoard(reader, "size=1&cursor=" + cursor).andExpect(status().isOk());
        String listSql = postStatement();

        statementLog.clear();
        mockMvc.perform(get("/api/v1/board-posts")
                        .queryParam("q", "밴드")
                        .queryParam("size", "1")
                        .queryParam("cursor", cursor)
                        .header("Authorization", bearer(reader)))
                .andExpect(status().isOk());
        String searchSql = postStatement();

        assertThat(searchSql).contains(condition);
        assertThat(searchSql.replace(condition, "")).isEqualTo(listSql);
    }

    @Test
    void 이름으로_맞는_두_역할_작성자_2명의_쪽과_20명의_쪽의_SQL_문장_수가_같다() throws Exception {
        insertPost(eligibleArtist("artist0@example.com", "새벽0 밴드"), "RECRUITMENT", "아티스트 모집", "본문");
        insertPost(partnerWithProfile("partner0@example.com", "담당0", "새벽0 재단"), "RECRUITMENT", "담당자 모집", "본문");
        for (int i = 1; i <= 20; i++) {
            User author = i % 2 == 0
                    ? eligibleArtist("artist" + i + "@example.com", "새벽" + i + " 밴드")
                    : partnerWithProfile("partner" + i + "@example.com", "담당" + i, "새벽" + i + " 재단");
            insertPost(author, "FREE", "자유 " + i, "본문");
        }
        search("새벽");

        statementLog.clear();
        mockMvc.perform(get("/api/v1/board-posts")
                        .queryParam("q", "새벽")
                        .queryParam("category", "RECRUITMENT")
                        .header("Authorization", bearer(reader)))
                .andExpect(jsonPath("$.items.length()").value(2));
        long twoItems = statementLog.count();
        statementLog.clear();
        mockMvc.perform(get("/api/v1/board-posts")
                        .queryParam("q", "새벽")
                        .queryParam("category", "FREE")
                        .queryParam("size", "20")
                        .header("Authorization", bearer(reader)))
                .andExpect(jsonPath("$.items.length()").value(20));
        long twentyItems = statementLog.count();

        assertThat(twoItems).isPositive();
        assertThat(twentyItems).as("작성자 20명 쪽의 SQL 수").isEqualTo(twoItems);
    }

    /** 가장 최근에 기록된 board_posts 글 목록 문장. */
    private String postStatement() {
        return statementLog.statements().stream()
                .filter(sql -> sql.contains("FROM board_posts"))
                .findFirst()
                .orElseThrow();
    }

    private void search(String query) throws Exception {
        mockMvc.perform(get("/api/v1/board-posts").queryParam("q", query).header("Authorization", bearer(reader)))
                .andExpect(status().isOk());
    }
}
