package com.nsu.capstone.board.application;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 저장된 지우지 않은 게시글. {@code editedAt}은 고친 적이 없으면 null이다. */
record BoardPost(
        UUID id,
        UUID authorId,
        BoardCategory category,
        String title,
        String body,
        Instant createdAt,
        @Nullable Instant editedAt) {

    /** 정리한 분류·제목·본문이 저장된 값과 모두 같은지. */
    boolean hasSameContent(PostDraft draft) {
        return category == draft.category() && title.equals(draft.title()) && body.equals(draft.body());
    }

    /** 고친 내용과 수정 시각을 담은 새 글. 작성자·작성 시각은 그대로다. */
    BoardPost edited(PostDraft draft, Instant editedAt) {
        return new BoardPost(id, authorId, draft.category(), draft.title(), draft.body(), createdAt, editedAt);
    }
}
