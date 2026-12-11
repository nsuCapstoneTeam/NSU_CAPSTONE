package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** 게시글 목록의 쿼리 값(14 게시판 API §13.1, §10 "목록 쿼리 값"). */
class BoardPostListQueryApiIntegrationTest extends BoardPostIntegrationTestBase {

    private static final String VALID_CURSOR = cursor("v1:1760749200000000:0192f3a4-0000-7000-8000-000000000001");

    private User reader;

    @BeforeEach
    void reader() {
        reader = partnerWithProfile("reader@example.com", "새벽 기획", "새벽 기획사");
    }

    @Test
    void size를_보내지_않으면_한_쪽이_20개다() throws Exception {
        for (int i = 0; i < 21; i++) {
            insertPostAt(reader, UUID.randomUUID(), "FREE", "글 " + i, NOW.plusSeconds(i));
        }

        JsonNode page = objectMapper.readTree(listBoard(reader, "")
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());

        assertThat(page.get("items")).hasSize(20);
        assertThat(page.get("nextCursor").isNull()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "size=0",
                "size=101",
                "size=-1",
                "size=abc",
                "size=1.5",
                "size=",
                "category=free",
                "category=NOTICE",
                "category=",
                "category=FREE&category=RECRUITMENT",
                "category=FREE&category=FREE",
                "size=20&size=20",
                "cursor=!!!",
                "cursor=" + "VALID&cursor=VALID",
            })
    void size와_category가_규칙_밖이거나_같은_이름을_두_번_보내면_400_VALIDATION_ERROR다(String query) throws Exception {
        listBoard(reader, query.replace("VALID", VALID_CURSOR))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "v2:1760749200000000:0192f3a4-0000-7000-8000-000000000001",
                "v1:1760749200000000",
                "v1:1760749200000000:0192f3a4-0000-7000-8000-000000000001:x",
                "v1:-1:0192f3a4-0000-7000-8000-000000000001",
                "v1:253402300800000000:0192f3a4-0000-7000-8000-000000000001",
                "v1:1760749200000000:0192F3A4-0000-7000-8000-000000000001",
                "v1:01760749200000000:0192f3a4-0000-7000-8000-000000000001",
                "v1:1760749200000000:not-a-uuid",
            })
    void cursor의_내용이_우리가_만든_값이_아니면_400_VALIDATION_ERROR다(String text) throws Exception {
        listBoard(reader, "cursor=" + cursor(text))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 패딩을_붙인_cursor는_400_VALIDATION_ERROR다() throws Exception {
        listBoard(reader, "cursor=" + VALID_CURSOR).andExpect(status().isOk());

        listBoard(reader, "cursor=" + VALID_CURSOR + "=")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=1", "size=100", "category=RECRUITMENT", "category=FREE", "q=검색어&sort=old"})
    void 경계의_size와_목록의_분류와_모르는_파라미터는_통과한다(String query) throws Exception {
        insertPostAt(reader, UUID.randomUUID(), "FREE", "글", Instant.parse("2026-10-18T01:00:00Z"));

        listBoard(reader, query).andExpect(status().isOk());
    }

    private static String cursor(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
