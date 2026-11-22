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

    private static final RowMapper<CommentThread> THREAD =
            (rs, rowNum) -> new CommentThread(ROW.mapRow(rs, rowNum), rs.getInt("reply_count"));

    /** 행사의 최상위 댓글을 최신순으로 처음부터 {@code limit}개, 지우지 않은 답글 수와 함께 읽는다. */
    List<CommentThread> firstThreadPage(UUID eventId, int limit) {
        return jdbc.sql("""
                SELECT c.id, c.event_id, c.author_id, c.parent_id, c.body, c.created_at, c.edited_at, c.deleted_at,
                       (SELECT count(*) FROM event_comments r
                         WHERE r.parent_id = c.id AND r.deleted_at IS NULL) AS reply_count
                FROM event_comments c
                WHERE c.event_id = :eventId AND c.parent_id IS NULL
                  AND (c.deleted_at IS NULL
                       OR EXISTS (SELECT 1 FROM event_comments r
                                   WHERE r.parent_id = c.id AND r.deleted_at IS NULL))
                ORDER BY c.created_at DESC, c.id DESC
                LIMIT :limit""")
                .param("eventId", eventId)
                .param("limit", limit)
                .query(THREAD)
                .list();
    }

    /** 최상위 댓글의 지우지 않은 답글을 오래된순으로 처음부터 {@code limit}개 읽는다. */
    List<EventComment> firstReplyPage(UUID parentId, int limit) {
        return jdbc.sql("""
                SELECT id, event_id, author_id, parent_id, body, created_at, edited_at, deleted_at
                FROM event_comments
                WHERE parent_id = :parentId AND deleted_at IS NULL
                ORDER BY created_at, id
                LIMIT :limit""")
                .param("parentId", parentId)
                .param("limit", limit)
                .query(ROW)
                .list();
    }

    Optional<EventComment> find(UUID id) {
        return jdbc.sql("""
                SELECT id, event_id, author_id, parent_id, body, created_at, edited_at, deleted_at
                FROM event_comments WHERE id = :id""").param("id", id).query(ROW).optional();
    }

    /** 본문과 수정 시각을 비우고 지운 시각을 적는다. 이미 지운 댓글은 건드리지 않는다. */
    void markDeleted(UUID id, Instant deletedAt) {
        jdbc.sql("""
                UPDATE event_comments
                SET body = NULL, edited_at = NULL, deleted_at = :deletedAt
                WHERE id = :id AND deleted_at IS NULL""")
                .param("id", id)
                .param("deletedAt", OffsetDateTime.ofInstant(deletedAt, ZoneOffset.UTC))
                .update();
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
