package com.nsu.capstone.board.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.board.BoardPostIntegrationTestBase;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** board_posts를 쓰는 유일한 곳(ADR board_posts/00 "모듈 경계"). 실제 PostgreSQL로 확인한다. */
class BoardPostStoreIntegrationTest extends BoardPostIntegrationTestBase {

    private static final Instant CREATED_AT = Instant.parse("2026-12-07T05:00:00.123456Z");

    @Autowired
    BoardPostStore store;

    @Test
    void 새_글을_저장하면_저장한_글을_돌려준다() {
        UUID id = uuidV7Generator.generate();
        PostDraft draft = new PostDraft(BoardCategory.RECRUITMENT, "제목", "본문\n둘째 줄");

        PostWrite result = store.insert(id, partner.getId(), UUID.randomUUID(), draft, CREATED_AT);

        assertThat(result)
                .isEqualTo(new PostWrite.Created(
                        new BoardPost(id, partner.getId(), BoardCategory.RECRUITMENT, "제목", "본문\n둘째 줄", CREATED_AT, null)));
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 작성자가_지우면_제목_본문_해시를_비우고_지운_시각을_남긴다() {
        UUID id = uuidV7Generator.generate();
        store.insert(id, partner.getId(), UUID.randomUUID(), new PostDraft(BoardCategory.FREE, "제목", "본문"), CREATED_AT);
        Instant deletedAt = CREATED_AT.plusSeconds(30);

        boolean deleted = store.softDelete(id, partner.getId(), deletedAt);

        assertThat(deleted).isTrue();
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT title, body, request_hash, deleted_at = ? AS at_now FROM board_posts WHERE id = ?",
                        java.sql.Timestamp.from(deletedAt),
                        id))
                .containsEntry("title", null)
                .containsEntry("body", null)
                .containsEntry("request_hash", null)
                .containsEntry("at_now", true);
    }

    @Test
    void 이미_지운_글이나_남의_글은_바꾸지_않고_false를_돌려준다() {
        UUID id = uuidV7Generator.generate();
        store.insert(id, partner.getId(), UUID.randomUUID(), new PostDraft(BoardCategory.FREE, "제목", "본문"), CREATED_AT);

        assertThat(store.softDelete(id, UUID.randomUUID(), CREATED_AT.plusSeconds(1)))
                .isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT title FROM board_posts WHERE id = ?", String.class, id))
                .isEqualTo("제목");

        assertThat(store.softDelete(id, partner.getId(), CREATED_AT.plusSeconds(2)))
                .isTrue();
        assertThat(store.softDelete(id, partner.getId(), CREATED_AT.plusSeconds(3)))
                .isFalse();
    }

    @Test
    void 지운_글의_키로_다시_저장하면_Deleted를_돌려주고_새_글을_만들지_않는다() {
        UUID key = UUID.randomUUID();
        UUID id = uuidV7Generator.generate();
        store.insert(id, partner.getId(), key, new PostDraft(BoardCategory.FREE, "제목", "본문"), CREATED_AT);
        store.softDelete(id, partner.getId(), CREATED_AT.plusSeconds(1));

        PostWrite again = store.insert(
                uuidV7Generator.generate(),
                partner.getId(),
                key,
                new PostDraft(BoardCategory.FREE, "제목", "본문"),
                CREATED_AT.plusSeconds(2));

        assertThat(again).isEqualTo(new PostWrite.Deleted());
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 다른_작성자는_같은_키로_따로_저장한다() {
        UUID key = UUID.randomUUID();
        PostDraft draft = new PostDraft(BoardCategory.FREE, "제목", "본문");
        store.insert(uuidV7Generator.generate(), partner.getId(), key, draft, CREATED_AT);

        PostWrite other = store.insert(
                uuidV7Generator.generate(),
                newUser(com.nsu.capstone.identity.domain.UserRole.ARTIST, "other@example.com")
                        .getId(),
                key,
                draft,
                CREATED_AT);

        assertThat(other).isInstanceOf(PostWrite.Created.class);
        assertThat(postCount()).isEqualTo(2);
    }

    @Test
    void 글의_작성자와_지운_시각을_지운_글도_읽는다() {
        UUID id = uuidV7Generator.generate();
        store.insert(id, partner.getId(), UUID.randomUUID(), new PostDraft(BoardCategory.FREE, "제목", "본문"), CREATED_AT);

        assertThat(store.owner(id)).contains(new PostOwner(partner.getId(), null));

        Instant deletedAt = CREATED_AT.plusSeconds(1);
        store.softDelete(id, partner.getId(), deletedAt);

        assertThat(store.owner(id)).contains(new PostOwner(partner.getId(), deletedAt));
        assertThat(store.owner(UUID.randomUUID())).isEmpty();
    }

    @Test
    void 같은_작성자의_같은_키로_다시_저장하면_먼저_저장한_글과_해시를_돌려주고_아무것도_바꾸지_않는다() {
        UUID key = UUID.randomUUID();
        PostDraft first = new PostDraft(BoardCategory.FREE, "처음 제목", "처음 본문");
        UUID firstId = uuidV7Generator.generate();
        store.insert(firstId, partner.getId(), key, first, CREATED_AT);

        PostWrite again = store.insert(
                uuidV7Generator.generate(),
                partner.getId(),
                key,
                new PostDraft(BoardCategory.RECRUITMENT, "다른 제목", "다른 본문"),
                CREATED_AT.plusSeconds(60));

        assertThat(again)
                .isEqualTo(new PostWrite.Existing(
                        new BoardPost(firstId, partner.getId(), BoardCategory.FREE, "처음 제목", "처음 본문", CREATED_AT, null),
                        first.requestHash()));
        assertThat(postCount()).isEqualTo(1);
    }
}
