package com.nsu.capstone.board.presentation.dto;

import com.nsu.capstone.board.application.BoardCategory;
import com.nsu.capstone.board.application.BoardPostView;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.identity.domain.UserRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 게시글 응답(14 게시판 API §4). 모든 키가 항상 있다(00 §3). 불리언 이름은 is로 시작한다(00 §2). */
public record BoardPostResponse(
        UUID id,
        BoardCategory category,
        String title,
        String body,
        Author author,
        boolean isMine,
        String createdAt,
        @Schema(types = {"string", "null"}) @Nullable String editedAt) {

    private static final DateTimeFormatter INSTANT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(Event.ZONE);

    /** 스키마 이름을 따로 둔다. 댓글의 Author와 같은 이름이면 문서에서 한쪽이 다른 쪽을 덮는다. */
    @Schema(name = "BoardPostAuthor")
    public record Author(
            UserRole role,
            @Schema(types = {"string", "null"}) @Nullable String name) {}

    public static BoardPostResponse from(BoardPostView view) {
        return new BoardPostResponse(
                view.id(),
                view.category(),
                view.title(),
                view.body(),
                new Author(view.author().role(), view.author().name()),
                view.isMine(),
                INSTANT.format(view.createdAt()),
                view.editedAt() == null ? null : INSTANT.format(view.editedAt()));
    }
}
