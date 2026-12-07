package com.nsu.capstone.board;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;

/** 게시글(14 게시판 API) 통합 테스트의 공통 도구. 게시글이 사용자를 참조하므로 끝날 때마다 지운다. */
public abstract class BoardPostIntegrationTestBase extends EventIntegrationTestBase {

    public static final String HASH = "a".repeat(64);

    @AfterEach
    protected void deleteBoardPosts() {
        jdbcTemplate.update("DELETE FROM board_posts");
    }

    /** 분류·제목·본문·키를 정해 지우지 않은 글을 SQL로 직접 넣는다. 앱의 검사를 거치지 않는다. */
    public void insertPost(User author, String category, String title, String body) {
        insertPost(author, UUID.randomUUID(), category, title, body);
    }

    public void insertPost(User author, UUID key, String category, String title, String body) {
        jdbcTemplate.update(
                "INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                uuidV7Generator.generate(),
                author.getId(),
                category,
                title,
                body,
                Timestamp.from(Instant.parse("2026-12-07T05:00:00Z")),
                key,
                HASH);
    }

    public int postCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM board_posts", Integer.class);
    }
}
