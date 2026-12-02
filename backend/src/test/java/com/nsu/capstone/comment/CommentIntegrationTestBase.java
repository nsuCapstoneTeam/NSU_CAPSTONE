package com.nsu.capstone.comment;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 행사 댓글(10 행사 댓글 API) 통합 테스트의 공통 도구. 댓글이 사용자와 행사를 참조하므로 끝날 때마다 지운다. */
abstract class CommentIntegrationTestBase extends EventIntegrationTestBase {

    @Autowired
    EventPartnerProfileRepository partnerProfiles;

    @AfterEach
    void deleteComments() {
        jdbcTemplate.update("DELETE FROM event_comments");
        jdbcTemplate.update("DELETE FROM event_partner_profiles");
        jdbcTemplate.update("DELETE FROM artist_profiles");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    /** 이 아티스트에게 SANDBOX 실명 본인확인 기록을 직접 만든다. */
    void verifyIdentity(User artist) {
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

    /** 활동명만 채운 아티스트 프로필을 저장한다. 이미 있으면 활동명을 바꾼다. */
    void giveArtistProfile(User artist, String name) {
        jdbcTemplate.update("""
                INSERT INTO artist_profiles (user_id, name, artist_types, genres, region_codes, updated_at)
                VALUES (?, ?, '{}', '{}', '{}', now())
                ON CONFLICT (user_id) DO UPDATE SET name = EXCLUDED.name
                """, artist.getId(), name);
    }

    void giveProfile(User user, String name, String organization) {
        partnerProfiles.upsert(user.getId(), new ProfileContent(name, organization, null, List.of(), List.of()), NOW);
    }

    User partnerWithProfile(String email, String name, String organization) {
        User user = newUser(UserRole.EVENT_PARTNER, email);
        giveProfile(user, name, organization);
        return user;
    }

    /** {@code partner}가 등록한 PUBLIC 행사의 id. */
    String publicEventId() throws Exception {
        return registeredId(validBody());
    }

    ResultActions postComment(User caller, String eventId, String body) throws Exception {
        return postCommentJson(caller, eventId, objectMapper.writeValueAsString(Map.of("body", body)));
    }

    /** 요청 본문 JSON을 그대로 보낸다. body가 없거나 null인 요청처럼 {@link #postComment}로 만들 수 없는 모양에 쓴다. */
    ResultActions postCommentJson(User caller, String eventId, String json) throws Exception {
        return mockMvc.perform(post("/api/v1/events/" + eventId + "/comments")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
    }

    ResultActions postReply(User caller, String commentId, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/comments/" + commentId + "/replies")
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("body", body))));
    }

    /** 쓰기 요청이 201로 끝났음을 확인하고 새 댓글의 id를 돌려준다. */
    String createdId(ResultActions created) throws Exception {
        return json(created.andExpect(status().isCreated())).get("id").asString();
    }

    ResultActions putComment(User caller, String commentId, String body) throws Exception {
        return putCommentJson(caller, commentId, objectMapper.writeValueAsString(Map.of("body", body)));
    }

    /** 요청 본문 JSON을 그대로 보낸다. */
    ResultActions putCommentJson(User caller, String commentId, String json) throws Exception {
        return mockMvc.perform(put("/api/v1/comments/" + commentId)
                .header("Authorization", bearer(caller))
                .contentType(APPLICATION_JSON)
                .content(json));
    }

    ResultActions deleteComment(User caller, String commentId) throws Exception {
        return mockMvc.perform(delete("/api/v1/comments/" + commentId).header("Authorization", bearer(caller)));
    }

    /** 저장 시각과 id를 정해 최상위 댓글 행을 직접 넣는다. API로는 만들 수 없는 같은 시각·같은 초의 항목에 쓴다. */
    void insertRoot(String id, String eventId, User author, String body, Instant createdAt) {
        jdbcTemplate.update(
                "INSERT INTO event_comments (id, event_id, author_id, body, created_at)"
                        + " VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?)",
                id,
                eventId,
                author.getId().toString(),
                body,
                Timestamp.from(createdAt));
    }

    /** {@link #insertRoot}처럼 저장 시각과 id를 정해 답글 행을 직접 넣는다. */
    void insertReply(String id, String eventId, String parentId, User author, String body, Instant createdAt) {
        jdbcTemplate.update(
                "INSERT INTO event_comments (id, event_id, author_id, parent_id, body, created_at)"
                        + " VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?)",
                id,
                eventId,
                author.getId().toString(),
                parentId,
                body,
                Timestamp.from(createdAt));
    }

    ResultActions getReplies(User caller, String commentId) throws Exception {
        return getReplies(caller, commentId, "");
    }

    /** {@code query}는 {@code size=2&cursor=...}처럼 물음표 없이 쓴다. */
    ResultActions getReplies(User caller, String commentId, String query) throws Exception {
        return mockMvc.perform(
                get("/api/v1/comments/" + commentId + "/replies?" + query).header("Authorization", bearer(caller)));
    }

    ResultActions getThreads(User caller, String eventId) throws Exception {
        return getThreads(caller, eventId, "");
    }

    /** {@code query}는 {@code size=2&cursor=...}처럼 물음표 없이 쓴다. */
    ResultActions getThreads(User caller, String eventId, String query) throws Exception {
        return mockMvc.perform(
                get("/api/v1/events/" + eventId + "/comments?" + query).header("Authorization", bearer(caller)));
    }

    void setStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    int commentCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM event_comments", Integer.class);
    }

    JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
