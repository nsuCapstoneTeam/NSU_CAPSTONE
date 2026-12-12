package com.nsu.capstone.board;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.partner.profile.application.ProfileContent;
import com.nsu.capstone.partner.profile.repository.EventPartnerProfileRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** 게시글(14 게시판 API) 통합 테스트의 공통 도구. 게시글이 사용자를 참조하므로 끝날 때마다 지운다. */
@TestPropertySource(
        properties = {
            // 한 계정으로 글을 많이 쓰는 테스트가 요청 한도에 걸리지 않게 넉넉히 둔다
            "user-request-limit.budgets.board-post.capacity=1000",
            "user-request-limit.budgets.board-post.refill-every=PT1S"
        })
public abstract class BoardPostIntegrationTestBase extends EventIntegrationTestBase {

    public static final String HASH = "a".repeat(64);

    @Autowired
    protected EventPartnerProfileRepository partnerProfiles;

    @AfterEach
    protected void deleteBoardPosts() {
        jdbcTemplate.update("DELETE FROM board_posts");
        jdbcTemplate.update("DELETE FROM event_partner_profiles");
        jdbcTemplate.update("DELETE FROM artist_profiles");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    /** 프로필을 등록한 행사 파트너. 글을 쓸 수 있다. */
    protected User partnerWithProfile(String email, String name, String organization) {
        User user = newUser(UserRole.EVENT_PARTNER, email);
        partnerProfiles.upsert(user.getId(), new ProfileContent(name, organization, null, List.of(), List.of()), NOW);
        return user;
    }

    /** 활동명만 채운 아티스트 프로필을 저장한다. 이미 있으면 활동명을 바꾼다. */
    protected void giveArtistProfile(User artist, String name) {
        jdbcTemplate.update("""
                INSERT INTO artist_profiles (user_id, name, artist_types, genres, region_codes, updated_at)
                VALUES (?, ?, '{}', '{}', '{}', now())
                ON CONFLICT (user_id) DO UPDATE SET name = EXCLUDED.name
                """, artist.getId(), name);
    }

    /** 이 아티스트에게 SANDBOX 실명 본인확인 기록을 직접 만든다. */
    protected void verifyIdentity(User artist) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verification_attempts (id, user_id, status, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', now(), now() + interval '15 minutes', now())
                """, attemptId, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO identity_verifications (id, user_id, attempt_id, source, verified_at)
                VALUES (?, ?, ?, 'SANDBOX', now())
                """, uuidV7Generator.generate(), artist.getId(), attemptId);
    }

    /** 본인확인과 프로필을 모두 갖춰 글을 쓸 수 있는 아티스트. */
    protected User eligibleArtist(String email, String name) {
        User artist = newUser(UserRole.ARTIST, email);
        giveArtistProfile(artist, name);
        verifyIdentity(artist);
        return artist;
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

    /** id와 저장 시각을 정해 지우지 않은 글을 SQL로 직접 넣는다. 같은 작성 시각의 정렬을 확인할 때 쓴다. */
    protected void insertPostAt(User author, UUID id, String category, String title, Instant createdAt) {
        jdbcTemplate.update(
                "INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id,
                author.getId(),
                category,
                title,
                "본문",
                Timestamp.from(createdAt),
                UUID.randomUUID(),
                HASH);
    }

    /** 요청 본문 JSON을 그대로 보낸다. */
    protected ResultActions postBoardJson(User caller, String key, String json) throws Exception {
        var request = post("/api/v1/board-posts")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json);
        return mockMvc.perform(key == null ? request : request.header("Idempotency-Key", key));
    }

    protected ResultActions postBoard(User caller, UUID key, String category, String title, String body)
            throws Exception {
        return postBoardJson(
                caller,
                key.toString(),
                objectMapper.writeValueAsString(Map.of("category", category, "title", title, "body", body)));
    }

    /** 수정 요청 본문 JSON을 그대로 보낸다. */
    protected ResultActions putBoardJson(User caller, String postId, String json) throws Exception {
        return mockMvc.perform(put("/api/v1/board-posts/" + postId)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
    }

    protected ResultActions putBoard(User caller, String postId, String category, String title, String body)
            throws Exception {
        return putBoardJson(
                caller,
                postId,
                objectMapper.writeValueAsString(Map.of("category", category, "title", title, "body", body)));
    }

    protected ResultActions deleteBoard(User caller, String postId) throws Exception {
        return mockMvc.perform(delete("/api/v1/board-posts/" + postId).header("Authorization", bearer(caller)));
    }

    protected ResultActions getBoard(User caller, String postId) throws Exception {
        return mockMvc.perform(get("/api/v1/board-posts/" + postId).header("Authorization", bearer(caller)));
    }

    /** 목록을 부른다. {@code query}는 {@code ?} 뒤의 문자열 그대로다(빈 문자열이면 쿼리 없음). */
    protected ResultActions listBoard(User caller, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/board-posts" + (query.isEmpty() ? "" : "?" + query))
                .header("Authorization", bearer(caller)));
    }

    public int postCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM board_posts", Integer.class);
    }
}
