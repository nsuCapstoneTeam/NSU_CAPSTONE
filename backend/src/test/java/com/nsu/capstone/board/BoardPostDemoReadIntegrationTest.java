package com.nsu.capstone.board;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 시연 서버의 쓰기 차단은 읽기를 막지 않는다(14 게시판 API §2, §10 "읽기 자격"). */
@TestPropertySource(
        properties = {"nsu.test.demo-write.real-decision=true", "app.demo-write.allowed-emails=team+demo-01@example.com"
        })
class BoardPostDemoReadIntegrationTest extends BoardPostIntegrationTestBase {

    @Test
    void 허용_목록_밖_계정도_목록과_상세를_읽는다() throws Exception {
        User team = partnerWithProfile("team+demo-01@example.com", "팀 담당", "팀 기획사");
        postBoard(team, UUID.randomUUID(), "FREE", "제목", "본문").andExpect(status().isCreated());
        String id = jdbcTemplate.queryForObject("SELECT id::text FROM board_posts", String.class);
        User outsider = newUser(UserRole.ARTIST, "outsider@example.com");

        listBoard(outsider, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id));
        getBoard(outsider, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        postBoard(outsider, UUID.randomUUID(), "FREE", "제목", "본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEMO_WRITE_NOT_ALLOWED"));
    }
}
