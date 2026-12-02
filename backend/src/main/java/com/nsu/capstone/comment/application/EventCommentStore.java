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

    // 처음 쪽과 다음 쪽은 SQL을 따로 둔다. 같은 문장에 "cursor가 없으면" 조건을 섞으면 계획이 흐트러진다.
    private static final String THREAD_SELECT = """
            SELECT c.id, c.event_id, c.author_id, c.parent_id, c.body, c.created_at, c.edited_at, c.deleted_at,
                   (SELECT count(*) FROM event_comments r
                     WHERE r.parent_id = c.id AND r.deleted_at IS NULL) AS reply_count
            FROM event_comments c
            WHERE c.event_id = :eventId AND c.parent_id IS NULL
              AND (c.deleted_at IS NULL
                   OR EXISTS (SELECT 1 FROM event_comments r
                               WHERE r.parent_id = c.id AND r.deleted_at IS NULL))
            """;
    private static final String THREAD_AFTER = "  AND (c.created_at, c.id) < (:createdAt, :id)\n";
    private static final String THREAD_ORDER = "ORDER BY c.created_at DESC, c.id DESC\nLIMIT :limit";

    /** 행사의 최상위 댓글을 최신순으로 처음부터 {@code limit}개, 지우지 않은 답글 수와 함께 읽는다. */
    List<CommentThread> firstThreadPage(UUID eventId, int limit) {
        return jdbc.sql(THREAD_SELECT + THREAD_ORDER)
                .param("eventId", eventId)
                .param("limit", limit)
                .query(THREAD)
                .list();
    }

    /** {@link #firstThreadPage}와 같고, cursor 뒤(더 오래된 쪽)부터 읽는다. */
    List<CommentThread> threadPageAfter(UUID eventId, CommentCursor cursor, int limit) {
        return jdbc.sql(THREAD_SELECT + THREAD_AFTER + THREAD_ORDER)
                .param("eventId", eventId)
                .param("createdAt", OffsetDateTime.ofInstant(cursor.createdAt(), ZoneOffset.UTC))
                .param("id", cursor.id())
                .param("limit", limit)
                .query(THREAD)
                .list();
    }

    private static final String REPLY_SELECT = """
            SELECT id, event_id, author_id, parent_id, body, created_at, edited_at, deleted_at
            FROM event_comments
            WHERE parent_id = :parentId AND deleted_at IS NULL
            """;
    private static final String REPLY_AFTER = "  AND (created_at, id) > (:createdAt, :id)\n";
    private static final String REPLY_ORDER = "ORDER BY created_at, id\nLIMIT :limit";

    /** 최상위 댓글의 지우지 않은 답글을 오래된순으로 처음부터 {@code limit}개 읽는다. */
    List<EventComment> firstReplyPage(UUID parentId, int limit) {
        return jdbc.sql(REPLY_SELECT + REPLY_ORDER)
                .param("parentId", parentId)
                .param("limit", limit)
                .query(ROW)
                .list();
    }

    /** {@link #firstReplyPage}와 같고, cursor 뒤(더 최근 쪽)부터 읽는다. */
    List<EventComment> replyPageAfter(UUID parentId, CommentCursor cursor, int limit) {
        return jdbc.sql(REPLY_SELECT + REPLY_AFTER + REPLY_ORDER)
                .param("parentId", parentId)
                .param("createdAt", OffsetDateTime.ofInstant(cursor.createdAt(), ZoneOffset.UTC))
                .param("id", cursor.id())
                .param("limit", limit)
                .query(ROW)
                .list();
    }

    /**
     * 이 트랜잭션이 잠금 하나를 기다리는 시간을 3초로 제한한다. {@code SET LOCAL}이라 트랜잭션이 끝나면 사라진다.
     * 쓰기·답글·수정·삭제 트랜잭션이 첫 문장으로 부른다(10 계약 §8.1).
     */
    void capLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    int liveReplyCount(UUID rootId) {
        return jdbc.sql("SELECT count(*) FROM event_comments WHERE parent_id = :rootId AND deleted_at IS NULL")
                .param("rootId", rootId)
                .query(Integer.class)
                .single();
    }

    /** 본문과 수정 시각을 바꾼다. {@link #findForEdit}로 잠근, 지우지 않은 댓글에만 부른다. */
    void updateBody(UUID id, String body, Instant editedAt) {
        jdbc.sql("UPDATE event_comments SET body = :body, edited_at = :editedAt WHERE id = :id")
                .param("id", id)
                .param("body", body)
                .param("editedAt", OffsetDateTime.ofInstant(editedAt, ZoneOffset.UTC))
                .update();
    }

    private static final String SELECT_BY_ID = """
            SELECT id, event_id, author_id, parent_id, body, created_at, edited_at, deleted_at
            FROM event_comments WHERE id = :id
            """;

    Optional<EventComment> find(UUID id) {
        return jdbc.sql(SELECT_BY_ID).param("id", id).query(ROW).optional();
    }

    /**
     * {@link #find}와 같고, 트랜잭션이 끝날 때까지 행을 잠근다. 다른 수정·삭제가 잡고 있으면 기다린 뒤 최신 값을 읽는다.
     * {@code FOR UPDATE}가 아닌 이유는 답글 INSERT의 FK 검사({@code FOR KEY SHARE})를 막지 않기 위해서다.
     */
    Optional<EventComment> findForEdit(UUID id) {
        return jdbc.sql(SELECT_BY_ID + "FOR NO KEY UPDATE")
                .param("id", id)
                .query(ROW)
                .optional();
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
