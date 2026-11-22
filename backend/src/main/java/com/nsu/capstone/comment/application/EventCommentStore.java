package com.nsu.capstone.comment.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** event_comments를 읽고 쓰는 유일한 클래스(ADR event_comments/00 "모듈 경계"). */
@Repository
@RequiredArgsConstructor
class EventCommentStore {

    private static final RowMapper<EventComment> ROW = (rs, rowNum) -> new EventComment(
            rs.getObject("id", UUID.class),
            rs.getObject("event_id", UUID.class),
            rs.getObject("parent_id", UUID.class),
            rs.getObject("author_id", UUID.class),
            rs.getString("body"),
            instant(rs, "created_at"),
            instant(rs, "edited_at"),
            instant(rs, "deleted_at"));

    private final JdbcClient jdbc;

    /** 행사의 최상위 댓글을 최신순으로 처음부터 {@code limit}개 읽는다. */
    List<EventComment> firstThreadPage(UUID eventId, int limit) {
        return jdbc.sql("""
                SELECT id, event_id, author_id, parent_id, body, created_at, edited_at, deleted_at
                FROM event_comments
                WHERE event_id = :eventId AND parent_id IS NULL
                ORDER BY created_at DESC, id DESC
                LIMIT :limit""")
                .param("eventId", eventId)
                .param("limit", limit)
                .query(ROW)
                .list();
    }

    Optional<EventComment> find(UUID id) {
        return jdbc.sql("""
                SELECT id, event_id, author_id, parent_id, body, created_at, edited_at, deleted_at
                FROM event_comments WHERE id = :id""").param("id", id).query(ROW).optional();
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    void insert(EventComment comment) {
        jdbc.sql("""
                INSERT INTO event_comments (id, event_id, author_id, parent_id, body, created_at)
                VALUES (:id, :eventId, :authorId, :parentId, :body, :createdAt)""")
                .param("id", comment.id())
                .param("eventId", comment.eventId())
                .param("authorId", comment.authorId())
                .param("parentId", comment.parentId())
                .param("body", comment.body())
                .param("createdAt", OffsetDateTime.ofInstant(comment.createdAt(), ZoneOffset.UTC))
                .update();
    }
}
