package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** 목록 한 쪽의 SQL 문장 수는 작성자 수와 관계없이 같다(14 게시판 API §13.3, §10 "목록의 SQL 문장 수"). */
@Import(StatementCountingConfiguration.class)
class BoardPostListStatementCountIntegrationTest extends BoardPostIntegrationTestBase {

    @Autowired
    StatementLog statementLog;

    @Test
    void 두_역할_작성자_한_명씩의_2개_쪽과_스무_명의_20개_쪽의_SQL_문장_수가_같다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");
        insertPost(eligibleArtist("artist0@example.com", "밴드0"), "RECRUITMENT", "아티스트 모집", "본문");
        insertPost(partnerWithProfile("partner0@example.com", "담당0", "재단0"), "RECRUITMENT", "담당자 모집", "본문");
        for (int i = 1; i <= 20; i++) {
            User author = i % 2 == 0
                    ? eligibleArtist("artist" + i + "@example.com", "밴드" + i)
                    : partnerWithProfile("partner" + i + "@example.com", "담당" + i, "재단" + i);
            insertPost(author, UUID.randomUUID(), "FREE", "자유 " + i, "본문");
        }
        // 첫 요청에서만 생기는 준비 작업이 세는 값에 섞이지 않게 한 번 불러 둔다
        listBoard(reader, "category=RECRUITMENT").andExpect(status().isOk());

        statementLog.clear();
        listBoard(reader, "category=RECRUITMENT")
                .andExpect(jsonPath("$.items.length()").value(2));
        long twoItems = statementLog.count();
        statementLog.clear();
        listBoard(reader, "category=FREE&size=20")
                .andExpect(jsonPath("$.items.length()").value(20));
        long twentyItems = statementLog.count();

        assertThat(twoItems).as("두 역할 작성자 한 명씩, 글 2개 쪽의 SQL 수").isPositive();
        assertThat(twentyItems).as("두 역할 작성자 스무 명, 글 20개 쪽의 SQL 수").isEqualTo(twoItems);
    }
}
