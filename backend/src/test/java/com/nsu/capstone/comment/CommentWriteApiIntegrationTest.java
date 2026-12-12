package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** 댓글 쓰기(10 행사 댓글 API §1, §4). */
class CommentWriteApiIntegrationTest extends CommentIntegrationTestBase {

    @Test
    void 소속이_있는_EVENT_PARTNER가_PUBLIC_행사에_쓰면_201과_댓글을_돌려준다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        JsonNode comment = json(postComment(partner, eventId, "주차 가능한가요?").andExpect(status().isCreated()));

        assertThat(new ArrayList<>(comment.propertyNames()))
                .containsExactlyInAnyOrder(
                        "id",
                        "parentId",
                        "body",
                        "author",
                        "isMine",
                        "isDeleted",
                        "createdAt",
                        "editedAt",
                        "replyCount");
        assertThat(comment.get("id").asString()).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        assertThat(comment.get("parentId").isNull()).isTrue();
        assertThat(comment.get("body").asString()).isEqualTo("주차 가능한가요?");
        assertThat(new ArrayList<>(comment.get("author").propertyNames()))
                .containsExactlyInAnyOrder("role", "name", "isEventOwner");
        assertThat(comment.get("author").get("role").asString()).isEqualTo("EVENT_PARTNER");
        assertThat(comment.get("author").get("name").asString()).isEqualTo("남서울문화재단");
        assertThat(comment.get("author").get("isEventOwner").asBoolean()).isTrue();
        assertThat(comment.get("isMine").asBoolean()).isTrue();
        assertThat(comment.get("isDeleted").asBoolean()).isFalse();
        assertThat(comment.get("createdAt").asString()).isEqualTo("2026-10-18T10:00:00+09:00");
        assertThat(comment.get("editedAt").isNull()).isTrue();
        assertThat(comment.get("replyCount").asInt()).isZero();
    }

    @Test
    void PRIVATE_행사에는_등록자도_쓰지_못하고_404_EVENT_NOT_FOUND다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        Map<String, Object> body = validBody();
        body.put("visibility", "PRIVATE");
        String eventId = registeredId(body);

        postComment(partner, eventId, "주차 가능한가요?")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 삭제한_행사와_없는_행사에는_404_EVENT_NOT_FOUND다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String deletedId = publicEventId();
        mockMvc.perform(delete("/api/v1/events/" + deletedId).header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent());

        postComment(partner, deletedId, "주차 가능한가요?")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        postComment(partner, "0192f3a4-0000-7000-8000-000000000001", "주차 가능한가요?")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 취소한_행사와_시작한_행사에도_PUBLIC이면_쓴다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String cancelledId = publicEventId();
        mockMvc.perform(put("/api/v1/events/" + cancelledId + "/cancellation").header("Authorization", bearer(partner)))
                .andExpect(status().isOk());
        String startedId = publicEventId();
        clock.set(Instant.parse("2026-11-07T00:00:00Z"));

        postComment(partner, cancelledId, "취소 이유가 궁금합니다.").andExpect(status().isCreated());
        postComment(partner, startedId, "공연 잘 봤습니다.").andExpect(status().isCreated());
    }

    @ParameterizedTest
    @CsvSource({"SUSPENDED, 403, ACCESS_DENIED", "WITHDRAWN, 401, AUTHENTICATION_REQUIRED"})
    void 정지_계정은_403이고_탈퇴_계정은_401이며_행이_생기지_않는다(String status, int expectedStatus, String code) throws Exception {
        User other = partnerWithProfile("other@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        setStatus(other, status);

        postComment(other, eventId, "주차 가능한가요?")
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.code").value(code));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 프로필이_없는_EVENT_PARTNER는_403_PROFILE_REQUIRED이고_행이_생기지_않는다() throws Exception {
        String eventId = publicEventId();

        postComment(partner, eventId, "주차 가능한가요?")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 실명_본인확인을_하지_않은_ARTIST는_403_IDENTITY_VERIFICATION_REQUIRED다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String eventId = publicEventId();

        postComment(artist, eventId, "공연하고 싶습니다.")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("IDENTITY_VERIFICATION_REQUIRED"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 정지되고_본인확인도_안_한_ARTIST는_IDENTITY_VERIFICATION_REQUIRED가_아니라_ACCESS_DENIED다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        String eventId = publicEventId();
        setStatus(artist, "SUSPENDED");

        postComment(artist, eventId, "공연하고 싶습니다.")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(commentCount()).isZero();
    }

    @Test
    void 쓰기_자격이_없으면_없는_행사와_틀린_본문으로_보내도_403이다() throws Exception {
        User noProfile = newUser(UserRole.EVENT_PARTNER, "noprofile@example.com");
        User suspended = partnerWithProfile("suspended@example.com", "박담당", "다른재단");
        setStatus(suspended, "SUSPENDED");
        String missingEventId = "0192f3a4-0000-7000-8000-000000000001";

        postCommentJson(noProfile, missingEventId, "{}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROFILE_REQUIRED"));
        postCommentJson(suspended, missingEventId, "{\"body\": \"\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(commentCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"body\": null}"})
    void 본문이_없거나_null이면_400_VALIDATION_ERROR다(String json) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String eventId = publicEventId();

        postCommentJson(partner, eventId, json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(commentCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "0192F3A4-0000-7000-8000-000000000001", "0192f3a4000070008000000000000001"})
    void 행사_id_형식이_틀리면_400_INVALID_EVENT_ID다(String eventId) throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");

        postComment(partner, eventId, "주차 가능한가요?")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_ID"));
    }
}
