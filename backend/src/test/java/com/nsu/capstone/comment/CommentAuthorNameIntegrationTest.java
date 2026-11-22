package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import com.nsu.capstone.partner.profile.repository.EventPartnerProfileRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/** 작성자 표시 이름(10 행사 댓글 API §4.1)은 쓸 때가 아니라 읽을 때 지금 프로필에서 만든다. */
class CommentAuthorNameIntegrationTest extends CommentIntegrationTestBase {

    @MockitoSpyBean
    EventPartnerProfileRepository profileRepository;

    @Autowired
    EventPartnerProfiles partnerProfiles;

    @Test
    void 소속이_없는_EVENT_PARTNER의_표시_이름은_담당자_이름이다() throws Exception {
        giveProfile(partner, "김담당", null);
        String eventId = publicEventId();
        postComment(partner, eventId, "주차 가능한가요?").andExpect(status().isCreated());

        JsonNode author = firstAuthor(eventId);

        assertThat(author.get("role").asString()).isEqualTo("EVENT_PARTNER");
        assertThat(author.get("name").asString()).isEqualTo("김담당");
    }

    @Test
    void 탈퇴한_작성자의_이름은_프로필이_남아_있어도_null이다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        User reader = partnerWithProfile("reader@example.com", "박담당", "다른재단");
        String eventId = publicEventId();
        postComment(partner, eventId, "주차 가능한가요?").andExpect(status().isCreated());
        setStatus(partner, "WITHDRAWN");

        JsonNode author = json(getThreads(reader, eventId).andExpect(status().isOk()))
                .get("items")
                .get(0)
                .get("author");

        assertThat(author.get("role").asString()).isEqualTo("EVENT_PARTNER");
        assertThat(author.get("name").isNull()).isTrue();
    }

    @Test
    void 사용자_목록이_비면_프로필_SQL을_보내지_않는다() {
        assertThat(partnerProfiles.displayNames(List.of())).isEmpty();

        verify(profileRepository, never()).findNames(any());
    }

    private JsonNode firstAuthor(String eventId) throws Exception {
        return json(getThreads(partner, eventId).andExpect(status().isOk()))
                .get("items")
                .get(0)
                .get("author");
    }
}
