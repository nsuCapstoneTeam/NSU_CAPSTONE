package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 여러 요청을 잇는 흐름과 작성 자격·표시 이름(14 게시판 API §2·§4·§5·§10). 목록 API 없이 확인한다. */
class BoardPostContractApiIntegrationTest extends BoardPostIntegrationTestBase {

    private User writer;

    @BeforeEach
    void newWriter() {
        writer = partnerWithProfile("writer@example.com", "김담당", "새벽 기획사");
    }

    @Test
    void 두_역할이_두_분류에_모두_쓰고_ARTIST의_표시_이름은_활동명이다() throws Exception {
        User artist = eligibleArtist("artist@example.com", "밤바다");

        for (String category : new String[] {"RECRUITMENT", "FREE"}) {
            postBoard(writer, UUID.randomUUID(), category, "제목", "본문").andExpect(status().isCreated());
            postBoard(artist, UUID.randomUUID(), category, "제목", "본문")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.author.role").value("ARTIST"))
                    .andExpect(jsonPath("$.author.name").value("밤바다"));
        }
    }

    @Test
    void 소속_없는_EVENT_PARTNER는_담당자_이름이고_다시_보낼_때는_바뀐_이름을_보인다() throws Exception {
        User solo = partnerWithProfile("solo@example.com", "박담당", null);
        UUID key = UUID.randomUUID();
        postBoard(solo, key, "FREE", "제목", "본문")
                .andExpect(jsonPath("$.author.name").value("박담당"));

        jdbcTemplate.update("UPDATE event_partner_profiles SET name = '최담당' WHERE user_id = ?", solo.getId());

        postBoard(solo, key, "FREE", "제목", "본문")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.author.name").value("최담당"));
    }

    @Test
    void 자격이_없는_이유가_여럿이면_정지_본인확인_프로필_순으로_알린다() throws Exception {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        setStatus(suspended, "SUSPENDED");
        User unverified = newUser(UserRole.ARTIST, "unverified@example.com");

        expectError(post(suspended, UUID.randomUUID(), "제목"), 403, "ACCESS_DENIED");
        expectError(post(unverified, UUID.randomUUID(), "제목"), 403, "IDENTITY_VERIFICATION_REQUIRED");
        assertThat(postCount()).isZero();
    }

    @Test
    void 저장한_뒤_정지되면_같은_키도_403이고_정지가_풀리면_같은_글이다() throws Exception {
        UUID key = UUID.randomUUID();
        String id = idOf(post(writer, key, "제목"));

        setStatus(writer, "SUSPENDED");
        expectError(post(writer, key, "제목"), 403, "ACCESS_DENIED");
        setStatus(writer, "ACTIVE");

        assertThat(idOf(post(writer, key, "제목"))).isEqualTo(id);
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 정지된_작성자도_자기_글은_지운다() throws Exception {
        String id = idOf(post(writer, UUID.randomUUID(), "제목"));
        setStatus(writer, "SUSPENDED");

        deleteBoard(writer, id).andExpect(status().isNoContent());
    }

    @Test
    void 거절된_키로_고쳐_보내면_저장되고_같은_키로_다시_보내_id를_되찾아_지운다() throws Exception {
        UUID key = UUID.randomUUID();
        expectError(post(writer, key, " "), 400, "VALIDATION_ERROR");
        String saved = idOf(post(writer, key, "고친 제목"));

        String recovered = idOf(post(writer, key, "고친 제목"));

        assertThat(recovered).isEqualTo(saved);
        deleteBoard(writer, recovered).andExpect(status().isNoContent());
    }

    @Test
    void 자격_403으로_거절된_키는_자격을_갖춘_뒤_새_글이_된다() throws Exception {
        User later = newUser(UserRole.EVENT_PARTNER, "later@example.com");
        UUID key = UUID.randomUUID();
        expectError(post(later, key, "제목"), 403, "PROFILE_REQUIRED");

        jdbcTemplate.update(
                "UPDATE event_partner_profiles SET user_id = ? WHERE user_id = ?", later.getId(), writer.getId());

        post(later, key, "제목").andExpect(status().isCreated());
    }

    @Test
    void 응답을_잃은_작성자는_422의_postId로_지우고_그_뒤_같은_키는_내용과_상관없이_404다() throws Exception {
        UUID key = UUID.randomUUID();
        post(writer, key, "내용 A").andExpect(status().isCreated());

        String postId = json(post(writer, key, "내용 B").andExpect(status().isUnprocessableContent()))
                .get("postId")
                .asString();
        deleteBoard(writer, postId).andExpect(status().isNoContent());

        for (String title : new String[] {"내용 A", "내용 B"}) {
            ResultActions gone = post(writer, key, title);
            expectError(gone, 404, "BOARD_POST_NOT_FOUND");
            assertThat(json(gone).has("postId")).isFalse();
        }
    }

    @Test
    void 줄바꿈_표기만_다른_재전송은_같은_글이고_UUID_v7_키와_모르는_필드도_받는다() throws Exception {
        UUID key = uuidV7Generator.generate();
        String id = idOf(postBoard(writer, key, "FREE", "제목", "첫 줄\n둘째 줄"));

        assertThat(idOf(postBoard(writer, key, "FREE", "제목", "첫 줄\r\n둘째 줄\n"))).isEqualTo(id);
        postBoardJson(
                        writer,
                        UUID.randomUUID().toString(),
                        objectMapper.writeValueAsString(
                                Map.of("category", "FREE", "title", "제목", "body", "본문", "unknown", 1)))
                .andExpect(status().isCreated());
    }

    @Test
    void 행사_등록의_422와_게시글_400_본문에는_postId_키가_없다() throws Exception {
        String key = UUID.randomUUID().toString();
        register(writer, validBody(), key).andExpect(status().isCreated());
        Map<String, Object> changed = validBody();
        changed.put("name", "다른 이름");

        JsonNode reused = json(register(writer, changed, key).andExpect(status().isUnprocessableContent()));

        assertThat(reused.propertyNames()).containsExactlyInAnyOrder("code", "message");
        assertThat(json(post(writer, UUID.randomUUID(), " ")).propertyNames())
                .containsExactlyInAnyOrder("code", "message");
    }

    private ResultActions post(User caller, UUID key, String title) throws Exception {
        return postBoard(caller, key, "FREE", title, "본문");
    }

    private String idOf(ResultActions created) throws Exception {
        return json(created.andExpect(status().isCreated())).get("id").asString();
    }

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static void expectError(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private void setStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }
}
