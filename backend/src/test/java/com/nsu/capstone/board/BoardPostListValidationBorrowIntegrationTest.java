package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.ConnectionBorrowCountingConfiguration;
import com.nsu.capstone.identity.domain.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** 목록의 틀린 쿼리 값은 DB 연결을 빌리기 전에 400이다(14 게시판 API §7.1 순서, backend-verify 5-4). */
@Import(ConnectionBorrowCountingConfiguration.class)
@TestPropertySource(properties = "app.scheduling.enabled=false")
class BoardPostListValidationBorrowIntegrationTest extends BoardPostIntegrationTestBase {

    @Autowired
    ConnectionBorrowCountingConfiguration.BorrowCounter borrows;

    @Test
    void 코드포인트_101개의_검색어도_연결을_빌리지_않고_400이다() throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");

        int before = borrows.count();
        listBoard(reader, "q=" + "가".repeat(101))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(borrows.count() - before).as("연결 대여 횟수").isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=abc", "cursor=!!!", "category=NOTICE", "q=", "q=a&q=b"})
    void 틀린_쿼리_값은_연결을_빌리지_않고_400이다(String query) throws Exception {
        User reader = partnerWithProfile("reader@example.com", "읽는 담당", "읽는 기획사");

        int before = borrows.count();
        listBoard(reader, query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(borrows.count() - before).as("연결 대여 횟수").isZero();
    }
}
