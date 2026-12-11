package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 게시글 목록(14 게시판 API §13.1). */
class BoardPostListApiIntegrationTest extends BoardPostIntegrationTestBase {

    @Test
    void 목록은_작성_시각_내림차순이고_항목마다_게시글_모양과_호출자_기준_isMine을_준다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        User other = eligibleArtist("other@example.com", "새벽 밴드");
        clock.set(NOW.plusSeconds(60));
        postBoard(writer, UUID.randomUUID(), "RECRUITMENT", "먼저", "첫 글 본문").andExpect(status().isCreated());
        clock.set(NOW.plusSeconds(120));
        postBoard(other, UUID.randomUUID(), "FREE", "나중", "둘째 글 본문").andExpect(status().isCreated());

        JsonNode page = json(listBoard(writer, "").andExpect(status().isOk()));

        assertThat(page.propertyNames()).containsExactlyInAnyOrder("items", "nextCursor");
        assertThat(page.get("nextCursor").isNull()).isTrue();
        assertThat(titles(page)).containsExactly("나중", "먼저");
        JsonNode newer = page.get("items").get(0);
        assertThat(newer.propertyNames())
                .containsExactlyInAnyOrderElementsOf(
                        Set.of("id", "category", "title", "body", "author", "isMine", "createdAt"));
        assertThat(newer.get("body").asString()).isEqualTo("둘째 글 본문");
        assertThat(newer.get("author").get("role").asString()).isEqualTo("ARTIST");
        assertThat(newer.get("author").get("name").asString()).isEqualTo("새벽 밴드");
        assertThat(newer.get("isMine").asBoolean()).isFalse();
        assertThat(newer.get("createdAt").asString()).isEqualTo("2026-10-18T10:02:00+09:00");
        assertThat(page.get("items").get(1).get("isMine").asBoolean()).isTrue();
    }

    @Test
    void size만큼_끊어_주고_nextCursor를_넘기면_다음_쪽이며_마지막_쪽의_nextCursor는_null이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        for (int i = 1; i <= 5; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            postBoard(writer, UUID.randomUUID(), "FREE", "글 " + i, "본문").andExpect(status().isCreated());
        }

        JsonNode first = json(listBoard(writer, "size=2").andExpect(status().isOk()));
        JsonNode second = json(listBoard(writer, "size=2&cursor=" + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode third = json(listBoard(writer, "size=2&cursor=" + second.get("nextCursor").asString())
                .andExpect(status().isOk()));

        assertThat(titles(first)).containsExactly("글 5", "글 4");
        assertThat(titles(second)).containsExactly("글 3", "글 2");
        assertThat(titles(third)).containsExactly("글 1");
        assertThat(third.get("nextCursor").isNull()).isTrue();
    }

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static List<String> titles(JsonNode page) {
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }
}
