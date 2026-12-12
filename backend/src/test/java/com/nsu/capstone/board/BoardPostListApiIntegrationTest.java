package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.time.Instant;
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
                        Set.of("id", "category", "title", "body", "author", "isMine", "createdAt", "editedAt"));
        assertThat(newer.get("editedAt").isNull()).isTrue();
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
        JsonNode second = json(
                listBoard(writer, "size=2&cursor=" + first.get("nextCursor").asString())
                        .andExpect(status().isOk()));
        JsonNode third = json(
                listBoard(writer, "size=2&cursor=" + second.get("nextCursor").asString())
                        .andExpect(status().isOk()));

        assertThat(titles(first)).containsExactly("글 5", "글 4");
        assertThat(titles(second)).containsExactly("글 3", "글 2");
        assertThat(titles(third)).containsExactly("글 1");
        assertThat(third.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void 글_수가_size로_딱_나뉘면_둘째_쪽의_nextCursor가_null이고_글이_없으면_빈_쪽이다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        JsonNode empty = json(listBoard(writer, "").andExpect(status().isOk()));
        assertThat(empty.get("items")).isEmpty();
        assertThat(empty.get("nextCursor").isNull()).isTrue();
        for (int i = 1; i <= 4; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            postBoard(writer, UUID.randomUUID(), "FREE", "글 " + i, "본문").andExpect(status().isCreated());
        }

        JsonNode first = json(listBoard(writer, "size=2").andExpect(status().isOk()));
        JsonNode second = json(
                listBoard(writer, "size=2&cursor=" + first.get("nextCursor").asString())
                        .andExpect(status().isOk()));

        assertThat(titles(second)).containsExactly("글 2", "글 1");
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void 저장한_시각까지_같은_글은_id_내림차순이고_쪽_경계에서도_빠지지_않는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        Instant same = Instant.parse("2026-10-18T01:00:00.123456Z");
        insertPostAt(writer, UUID.fromString("0192f3a4-0000-7000-8000-000000000002"), "FREE", "가운데", same);
        insertPostAt(writer, UUID.fromString("0192f3a4-0000-7000-8000-000000000003"), "FREE", "큰 id", same);
        insertPostAt(writer, UUID.fromString("0192f3a4-0000-7000-8000-000000000001"), "FREE", "작은 id", same);

        JsonNode first = json(listBoard(writer, "size=2").andExpect(status().isOk()));
        JsonNode second = json(
                listBoard(writer, "size=2&cursor=" + first.get("nextCursor").asString())
                        .andExpect(status().isOk()));

        assertThat(titles(first)).containsExactly("큰 id", "가운데");
        assertThat(titles(second)).containsExactly("작은 id");
    }

    @Test
    void 같은_초에_쓴_글은_저장한_마이크로초_순서다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        insertPostAt(
                writer,
                UUID.fromString("0192f3a4-0000-7000-8000-000000000009"),
                "FREE",
                "앞선 마이크로초",
                Instant.parse("2026-10-18T01:00:00.000001Z"));
        insertPostAt(
                writer,
                UUID.fromString("0192f3a4-0000-7000-8000-000000000001"),
                "FREE",
                "늦은 마이크로초",
                Instant.parse("2026-10-18T01:00:00.000002Z"));

        JsonNode page = json(listBoard(writer, "").andExpect(status().isOk()));

        assertThat(titles(page)).containsExactly("늦은 마이크로초", "앞선 마이크로초");
        assertThat(page.get("items").get(0).get("createdAt").asString())
                .isEqualTo(page.get("items").get(1).get("createdAt").asString());
    }

    @Test
    void 넘기는_사이에_앞쪽_글을_지우거나_새_글을_써도_다음_쪽이_겹치거나_빠지지_않는다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            clock.set(NOW.plusSeconds(60L * i));
            ids.add(objectMapper
                    .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "글 " + i, "본문")
                            .andReturn()
                            .getResponse()
                            .getContentAsString())
                    .get("id")
                    .asString());
        }
        JsonNode first = json(listBoard(writer, "size=2").andExpect(status().isOk()));

        deleteBoard(writer, ids.get(4)).andExpect(status().isNoContent());
        clock.set(NOW.plusSeconds(600));
        postBoard(writer, UUID.randomUUID(), "FREE", "새 글", "본문").andExpect(status().isCreated());
        JsonNode second = json(
                listBoard(writer, "size=2&cursor=" + first.get("nextCursor").asString())
                        .andExpect(status().isOk()));

        assertThat(titles(first)).containsExactly("글 5", "글 4");
        assertThat(titles(second)).containsExactly("글 3", "글 2");
    }

    @Test
    void 분류를_주면_그_분류의_글만_주고_분류_목록도_쪽을_넘긴다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        String[] categories = {"RECRUITMENT", "FREE", "RECRUITMENT", "FREE", "RECRUITMENT"};
        for (int i = 0; i < categories.length; i++) {
            clock.set(NOW.plusSeconds(60L * (i + 1)));
            postBoard(writer, UUID.randomUUID(), categories[i], categories[i] + " " + (i + 1), "본문")
                    .andExpect(status().isCreated());
        }

        JsonNode first = json(listBoard(writer, "category=RECRUITMENT&size=2").andExpect(status().isOk()));
        JsonNode second = json(listBoard(
                        writer,
                        "category=RECRUITMENT&size=2&cursor="
                                + first.get("nextCursor").asString())
                .andExpect(status().isOk()));
        JsonNode free = json(listBoard(writer, "category=FREE").andExpect(status().isOk()));
        JsonNode all = json(listBoard(writer, "").andExpect(status().isOk()));

        assertThat(titles(first)).containsExactly("RECRUITMENT 5", "RECRUITMENT 3");
        assertThat(titles(second)).containsExactly("RECRUITMENT 1");
        assertThat(second.get("nextCursor").isNull()).isTrue();
        assertThat(titles(free)).containsExactly("FREE 4", "FREE 2");
        assertThat(titles(all)).hasSize(5);
    }

    @Test
    void 지운_글은_목록에서_빠진다() throws Exception {
        User writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        clock.set(NOW.plusSeconds(60));
        String deleted = objectMapper
                .readTree(postBoard(writer, UUID.randomUUID(), "FREE", "지울 글", "본문")
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
        clock.set(NOW.plusSeconds(120));
        postBoard(writer, UUID.randomUUID(), "FREE", "남는 글", "본문").andExpect(status().isCreated());
        deleteBoard(writer, deleted).andExpect(status().isNoContent());

        assertThat(titles(json(listBoard(writer, "").andExpect(status().isOk()))))
                .containsExactly("남는 글");
        assertThat(titles(json(listBoard(writer, "category=FREE").andExpect(status().isOk()))))
                .containsExactly("남는 글");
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
