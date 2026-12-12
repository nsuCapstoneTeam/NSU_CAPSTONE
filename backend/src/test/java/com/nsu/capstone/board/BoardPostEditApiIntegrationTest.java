package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 게시글 수정 API(14 게시판 API §14). */
class BoardPostEditApiIntegrationTest extends BoardPostIntegrationTestBase {

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String createdId(User writer, String category, String title, String body) throws Exception {
        return json(postBoard(writer, UUID.randomUUID(), category, title, body).andExpect(status().isCreated()))
                .get("id")
                .asString();
    }

    @Test
    void 작성자가_분류_제목_본문을_모두_바꾸면_200과_고친_글이고_목록과_상세에도_editedAt이_보인다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        clock.set(NOW.plusSeconds(60));
        JsonNode created = json(postBoard(writer, UUID.randomUUID(), "RECRUITMENT", "처음 제목", "처음 본문")
                .andExpect(status().isCreated()));
        String id = created.get("id").asString();
        Instant editedAt = NOW.plusSeconds(120).plusNanos(123_456_000);
        clock.set(editedAt);

        JsonNode edited = json(putBoard(writer, id, "FREE", " 새 제목 ", "새 본문\r\n둘째 줄")
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.category").value("FREE"))
                .andExpect(jsonPath("$.title").value("새 제목"))
                .andExpect(jsonPath("$.body").value("새 본문\n둘째 줄"))
                .andExpect(jsonPath("$.isMine").value(true))
                .andExpect(
                        jsonPath("$.createdAt").value(created.get("createdAt").asString()))
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:02:00+09:00")));

        assertThat(json(getBoard(writer, id)).get("editedAt").asString()).isEqualTo("2026-10-18T10:02:00+09:00");
        assertThat(json(listBoard(writer, "")).get("items").get(0)).isEqualTo(edited);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT edited_at = ? FROM board_posts WHERE id = ?::uuid",
                        Boolean.class,
                        java.sql.Timestamp.from(editedAt),
                        id))
                .isTrue();
    }

    private String rowVersion(String id) {
        return jdbcTemplate.queryForObject("SELECT xmin::text FROM board_posts WHERE id = ?::uuid", String.class, id);
    }

    @Test
    void 정리한_세_값이_저장된_값과_같으면_행을_바꾸지_않고_200이며_editedAt도_그대로다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");
        String untouched = rowVersion(id);

        putBoard(writer, id, "FREE", " 제목 ", "본문\r\n")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editedAt").value((Object) null));
        assertThat(rowVersion(id)).isEqualTo(untouched);

        clock.set(NOW.plusSeconds(60));
        putBoard(writer, id, "FREE", "고친 제목", "본문").andExpect(status().isOk());
        String edited = rowVersion(id);
        clock.set(NOW.plusSeconds(120));
        putBoard(writer, id, "FREE", "고친 제목", "본문")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:01:00+09:00"));
        assertThat(rowVersion(id)).isEqualTo(edited);
    }

    private static String raw(String category, String title, String body) {
        return "{\"category\":" + category + ",\"title\":" + title + ",\"body\":" + body + "}";
    }

    /** 작성(14 §10 "분류"·"제목"·"본문"·"필드 타입")이 거절하는 입력. 수정도 같은 상태와 code로 거절해야 한다. */
    private static List<String> rejectedByCreate() {
        String ok = "\"본문\"";
        String title = "\"제목\"";
        return List.of(
                "{}",
                raw("null", title, ok),
                raw("\"free\"", title, ok),
                raw("\"NOTICE\"", title, ok),
                raw("\"FREE\"", "\"\"", ok),
                raw("\"FREE\"", "\"\\u00a0 \\u00a0\"", ok),
                raw("\"FREE\"", "\"" + "😀".repeat(101) + "\"", ok),
                raw("\"FREE\"", "\"a\\u0000b\"", ok),
                raw("\"FREE\"", "\"a\\u0007b\"", ok),
                raw("\"FREE\"", "\"a\\u0085b\"", ok),
                raw("\"FREE\"", "\"a\\tb\"", ok),
                raw("\"FREE\"", "\"a\\nb\"", ok),
                raw("\"FREE\"", "\"\\tab\"", ok),
                raw("\"FREE\"", "\"a\\u2028b\"", ok),
                raw("\"FREE\"", "\"a\\u2029b\"", ok),
                raw("\"FREE\"", "\"a\\ud800b\"", ok),
                raw("\"FREE\"", title, "\"\""),
                raw("\"FREE\"", title, "\"\\n \\t \\u00a0\""),
                raw("\"FREE\"", title, "\"" + "😀".repeat(3001) + "\""),
                raw("\"FREE\"", title, "\"a\\u0000b\""),
                raw("\"FREE\"", title, "\"a\\u0007b\""),
                raw("\"FREE\"", title, "\"a\\u0085b\""),
                raw("\"FREE\"", title, "\"a\\ud800b\""),
                raw("\"FREE\"", title, "null"),
                "{\"category\":\"FREE\",\"title\":\"제목\"}",
                raw("\"FREE\"", "123", ok),
                raw("[\"FREE\"]", title, ok),
                raw("\"FREE\"", title, "true"),
                raw("\"FREE\"", "{}", ok),
                "{깨진",
                "");
    }

    private record Outcome(int status, String code) {}

    private Outcome outcome(MockHttpServletResponse response) throws Exception {
        String content = response.getContentAsString();
        JsonNode code = content.startsWith("{") ? objectMapper.readTree(content).get("code") : null;
        return new Outcome(response.getStatus(), code == null ? null : code.asString());
    }

    @Test
    void 작성이_거절하는_입력은_수정도_같은_상태와_code로_거절하고_글을_바꾸지_않는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");
        String untouched = rowVersion(id);

        for (String json : rejectedByCreate()) {
            Outcome created = outcome(postBoardJson(writer, UUID.randomUUID().toString(), json)
                    .andReturn()
                    .getResponse());
            Outcome edited = outcome(putBoardJson(writer, id, json).andReturn().getResponse());

            assertThat(created.status()).as("작성이 거절하는 입력: " + json).isEqualTo(400);
            assertThat(edited).as("수정의 결과: " + json).isEqualTo(created);
        }
        assertThat(rowVersion(id)).isEqualTo(untouched);
    }

    @Test
    void 남의_글은_403이고_지운_글과_없는_id는_404이고_형식이_틀린_id는_400이며_어느_경우도_행을_바꾸지_않는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        User other = partnerWithProfile("other@example.com", "다른 기획", "다른 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");
        String untouched = rowVersion(id);

        putBoard(other, id, "FREE", "남이 고침", "남이 고침")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(rowVersion(id)).isEqualTo(untouched);

        putBoard(writer, UUID.randomUUID().toString(), "FREE", "제목", "본문")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOARD_POST_NOT_FOUND"));
        for (String malformed :
                new String[] {"abc", UUID.randomUUID().toString().toUpperCase(), "123"}) {
            putBoard(writer, malformed, "FREE", "제목", "본문")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_BOARD_POST_ID"));
        }

        deleteBoard(writer, id).andExpect(status().isNoContent());
        String deleted = rowVersion(id);
        for (User caller : new User[] {writer, other}) {
            putBoard(caller, id, "FREE", "지운 글 고침", "지운 글 고침")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("BOARD_POST_NOT_FOUND"));
        }
        assertThat(rowVersion(id)).isEqualTo(deleted);
    }

    private void setStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    @Test
    void 쓰기_자격을_잃은_작성자의_수정은_403이고_글을_바꾸지_않으며_삭제는_된다() throws Exception {
        User suspended = partnerWithProfile("suspended@example.com", "정지 기획", "정지 기획사");
        User noProfile = partnerWithProfile("noprofile@example.com", "프로필 기획", "프로필 기획사");
        User unverified = eligibleArtist("unverified@example.com", "본인확인 밴드");
        String suspendedPost = createdId(suspended, "FREE", "제목", "본문");
        String noProfilePost = createdId(noProfile, "FREE", "제목", "본문");
        String unverifiedPost = createdId(unverified, "FREE", "제목", "본문");
        setStatus(suspended, "SUSPENDED");
        jdbcTemplate.update("DELETE FROM event_partner_profiles WHERE user_id = ?", noProfile.getId());
        jdbcTemplate.update("DELETE FROM identity_verifications WHERE user_id = ?", unverified.getId());
        String untouched = rowVersion(suspendedPost) + rowVersion(noProfilePost) + rowVersion(unverifiedPost);

        putBoard(suspended, suspendedPost, "FREE", "새 제목", "새 본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        putBoard(noProfile, noProfilePost, "FREE", "새 제목", "새 본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
        putBoard(unverified, unverifiedPost, "FREE", "새 제목", "새 본문")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("IDENTITY_VERIFICATION_REQUIRED"));

        assertThat(rowVersion(suspendedPost) + rowVersion(noProfilePost) + rowVersion(unverifiedPost))
                .isEqualTo(untouched);
        deleteBoard(suspended, suspendedPost).andExpect(status().isNoContent());
    }

    @Test
    void 쓰기_자격이_없으면_남의_글이나_없는_id에_틀린_내용을_보내도_403이고_자격이_있으면_400이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        User noProfile = newUser(com.nsu.capstone.identity.domain.UserRole.EVENT_PARTNER, "noprofile@example.com");
        String others = createdId(writer, "FREE", "제목", "본문");
        User eligible = partnerWithProfile("eligible@example.com", "자격 기획", "자격 기획사");
        String invalid = "{\"category\":\"FREE\",\"title\":\" \",\"body\":\"본문\"}";

        for (String id : new String[] {others, UUID.randomUUID().toString()}) {
            putBoardJson(noProfile, id, invalid)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
            putBoardJson(eligible, id, invalid)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void 토큰이_없으면_401이다() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                "/api/v1/board-posts/" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void 고친_글을_지우면_수정_시각도_제목_본문_내용_해시와_함께_비운다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");
        putBoard(writer, id, "FREE", "고친 제목", "고친 본문").andExpect(status().isOk());

        deleteBoard(writer, id).andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT num_nulls(title, body, request_hash, edited_at) = 4 AND deleted_at IS NOT NULL"
                                + " FROM board_posts WHERE id = ?::uuid",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void 고친_뒤_처음_키와_처음_내용으로_다시_보낸_작성은_201과_고친_글이고_고친_내용으로_보내면_422다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        UUID key = UUID.randomUUID();
        String id = json(postBoard(writer, key, "RECRUITMENT", "A 제목", "A 본문").andExpect(status().isCreated()))
                .get("id")
                .asString();
        String hash = jdbcTemplate.queryForObject(
                "SELECT request_hash FROM board_posts WHERE id = ?::uuid", String.class, id);
        clock.set(NOW.plusSeconds(60));
        putBoard(writer, id, "FREE", "B 제목", "B 본문").andExpect(status().isOk());

        postBoard(writer, key, "RECRUITMENT", "A 제목", "A 본문")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.category").value("FREE"))
                .andExpect(jsonPath("$.title").value("B 제목"))
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:01:00+09:00"));
        postBoard(writer, key, "FREE", "B 제목", "B 본문")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.postId").value(id));

        assertThat(postCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT request_hash FROM board_posts WHERE id = ?::uuid", String.class, id))
                .isEqualTo(hash);
    }

    @Test
    void 목록을_넘기는_사이_글을_고쳐도_다음_쪽이_겹치거나_빠지지_않고_고친_글은_같은_자리에_나온다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        java.util.Map<Integer, String> ids = new java.util.HashMap<>();
        for (int i = 1; i <= 5; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            ids.put(i, createdId(writer, "FREE", "글 " + i, "본문"));
        }
        clock.set(NOW.plusSeconds(600));

        JsonNode first = json(listBoard(writer, "size=2").andExpect(status().isOk()));
        putBoard(writer, ids.get(5), "FREE", "고친 글 5", "본문").andExpect(status().isOk());
        putBoard(writer, ids.get(2), "FREE", "고친 글 2", "본문").andExpect(status().isOk());
        JsonNode second = json(
                listBoard(writer, "size=2&cursor=" + first.get("nextCursor").asString())
                        .andExpect(status().isOk()));
        putBoard(writer, ids.get(1), "FREE", "고친 글 1", "본문").andExpect(status().isOk());
        JsonNode third = json(
                listBoard(writer, "size=2&cursor=" + second.get("nextCursor").asString())
                        .andExpect(status().isOk()));

        assertThat(titles(first)).containsExactly("글 5", "글 4");
        assertThat(titles(second)).containsExactly("글 3", "고친 글 2");
        assertThat(second.get("items").get(1).get("editedAt").asString()).isEqualTo("2026-10-18T10:10:00+09:00");
        assertThat(titles(third)).containsExactly("고친 글 1");
        assertThat(third.get("nextCursor").isNull()).isTrue();
        assertThat(titles(json(listBoard(writer, "")))).containsExactly("고친 글 5", "글 4", "글 3", "고친 글 2", "고친 글 1");
    }

    private static List<String> titles(JsonNode page) {
        List<String> titles = new java.util.ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }

    @Test
    void 분류만_다른_요청은_바꾼다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String id = createdId(writer, "FREE", "제목", "본문");

        putBoard(writer, id, "RECRUITMENT", "제목", "본문")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("RECRUITMENT"))
                .andExpect(jsonPath("$.editedAt").value("2026-10-18T10:00:00+09:00"));
    }
}
