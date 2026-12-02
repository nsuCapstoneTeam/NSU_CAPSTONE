package com.nsu.capstone.comment.presentation.dto;

import com.nsu.capstone.comment.application.CommentView;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.identity.domain.UserRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 댓글 응답(10 행사 댓글 API §4). 모든 키가 항상 있다(00 §3). 불리언 이름은 is로 시작한다(00 §2). */
public record CommentResponse(
        UUID id,
        @Schema(types = {"string", "null"}) @Nullable UUID parentId,
        @Schema(types = {"string", "null"}) @Nullable String body,
        @Nullable Author author,
        boolean isMine,
        boolean isDeleted,
        String createdAt,
        @Schema(types = {"string", "null"}) @Nullable String editedAt,
        @Schema(types = {"integer", "null"}) @Nullable Integer replyCount) {

    private static final DateTimeFormatter INSTANT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(Event.ZONE);

    public record Author(
            UserRole role,
            @Schema(types = {"string", "null"}) @Nullable String name,
            boolean isEventOwner) {}

    public static CommentResponse from(CommentView view) {
        CommentView.Author author = view.author();
        return new CommentResponse(
                view.id(),
                view.parentId(),
                view.body(),
                author == null ? null : new Author(author.role(), author.name(), author.isEventOwner()),
                view.isMine(),
                view.isDeleted(),
                time(view.createdAt()),
                view.editedAt() == null ? null : time(view.editedAt()),
                view.replyCount());
    }

    private static String time(Instant instant) {
        return INSTANT.format(instant);
    }
}
