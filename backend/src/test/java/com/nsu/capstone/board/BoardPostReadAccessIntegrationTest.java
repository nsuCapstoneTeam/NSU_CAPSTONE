package com.nsu.capstone.board;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 목록·상세의 읽기 자격(14 게시판 API §2, §10 "읽기 자격"). */
class BoardPostReadAccessIntegrationTest extends BoardPostIntegrationTestBase {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api/v1/board-posts",
                "/api/v1/board-posts?size=0",
                "/api/v1/board-posts/0192f3a4-0000-7000-8000-000000000001",
                "/api/v1/board-posts/NOT-A-UUID"
            })
    void 토큰이_없으면_쿼리나_경로_값이_틀려도_401이다(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void 본인확인_안_한_ARTIST와_정지된_사용자와_프로필_없는_사용자도_목록과_상세를_읽는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "제목", "본문")
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        User unverifiedArtist = newUser(UserRole.ARTIST, "unverified@example.com");
        giveArtistProfile(unverifiedArtist, "본인확인 전 밴드");
        User suspended = partnerWithProfile("suspended@example.com", "정지 담당", "정지 기획사");
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());
        User withoutProfile = newUser(UserRole.EVENT_PARTNER, "noprofile@example.com");

        for (User reader : List.of(unverifiedArtist, suspended, withoutProfile)) {
            listBoard(reader, "")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(id));
            getBoard(reader, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id));
        }
    }
}
