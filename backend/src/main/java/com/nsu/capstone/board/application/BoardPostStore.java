package com.nsu.capstone.board.application;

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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** board_posts를 읽고 쓰는 유일한 클래스(ADR board_posts/00 "모듈 경계"). */
@Repository
@RequiredArgsConstructor
class BoardPostStore {

    private static final String LATEST_FIRST = """
            SELECT id, author_id, category, title, body, created_at, edited_at
            FROM board_posts
            WHERE deleted_at IS NULL
            ORDER BY created_at DESC, id DESC
            LIMIT :limit""";
    private static final String LATEST_AFTER = """
            SELECT id, author_id, category, title, body, created_at, edited_at
            FROM board_posts
            WHERE deleted_at IS NULL AND (created_at, id) < (:createdAt, :id)
            ORDER BY created_at DESC, id DESC
            LIMIT :limit""";
    private static final String RECRUITMENT_FIRST = """
            SELECT id, author_id, category, title, body, created_at, edited_at
            FROM board_posts
            WHERE deleted_at IS NULL AND category = 'RECRUITMENT'
            ORDER BY created_at DESC, id DESC
            LIMIT :limit""";
    private static final String RECRUITMENT_AFTER = """
            SELECT id, author_id, category, title, body, created_at, edited_at
            FROM board_posts
            WHERE deleted_at IS NULL AND category = 'RECRUITMENT' AND (created_at, id) < (:createdAt, :id)
            ORDER BY created_at DESC, id DESC
            LIMIT :limit""";
    private static final String FREE_FIRST = """
            SELECT id, author_id, category, title, body, created_at, edited_at
            FROM board_posts
            WHERE deleted_at IS NULL AND category = 'FREE'
            ORDER BY created_at DESC, id DESC
            LIMIT :limit""";
    private static final String FREE_AFTER = """
            SELECT id, author_id, category, title, body, created_at, edited_at
            FROM board_posts
            WHERE deleted_at IS NULL AND category = 'FREE' AND (created_at, id) < (:createdAt, :id)
            ORDER BY created_at DESC, id DESC
            LIMIT :limit""";

    private final JdbcClient jdbc;

    /**
     * 이 트랜잭션이 잠금 하나를 3초까지만 기다리게 한다. 작성·삭제 트랜잭션이 첫 문장으로 부른다(14 계약 §8.1).
     * {@code SET LOCAL}이라 트랜잭션이 끝나면 풀린다.
     */
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /**
     * 글을 저장한다. 같은 (작성자, 키)의 글이 이미 있으면 아무것도 저장하지 않는다. 제약 이름으로 적어, 같은 열의 다른
     * 인덱스가 생겨도 대상이 모호해지지 않는다.
     */
    PostWrite insert(UUID id, UUID authorId, UUID key, PostDraft draft, Instant createdAt) {
        int inserted = jdbc.sql("""
                INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)
                VALUES (:id, :authorId, :category, :title, :body, :createdAt, :key, :requestHash)
                ON CONFLICT ON CONSTRAINT uk_board_posts_author_idempotency_key DO NOTHING""")
                .param("id", id)
                .param("authorId", authorId)
                .param("category", draft.category().name())
                .param("title", draft.title())
                .param("body", draft.body())
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .param("key", key)
                .param("requestHash", draft.requestHash())
                .update();
        if (inserted == 1) {
            return new PostWrite.Created(
                    new BoardPost(id, authorId, draft.category(), draft.title(), draft.body(), createdAt, null));
        }
        return sameKey(authorId, key);
    }

    /** 같은 (작성자, 키)로 먼저 저장된 글. 충돌한 {@code INSERT}가 앞 트랜잭션의 커밋을 기다린 뒤라 그 행이 보인다. */
    private PostWrite sameKey(UUID authorId, UUID key) {
        return jdbc.sql("""
                SELECT id, category, title, body, created_at, edited_at, deleted_at, request_hash
                FROM board_posts WHERE author_id = :authorId AND idempotency_key = :key""")
                .param("authorId", authorId)
                .param("key", key)
                .query((rs, rowNum) -> {
                    if (rs.getObject("deleted_at", OffsetDateTime.class) != null) {
                        return (PostWrite) new PostWrite.Deleted();
                    }
                    BoardPost post = new BoardPost(
                            rs.getObject("id", UUID.class),
                            authorId,
                            BoardCategory.valueOf(rs.getString("category")),
                            rs.getString("title"),
                            rs.getString("body"),
                            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                            instant(rs, "edited_at"));
                    return new PostWrite.Existing(post, rs.getString("request_hash"));
                })
                .single();
    }

    /**
     * 작성자의 지우지 않은 글을 지운다. 제목·본문·내용 해시·수정 시각을 비우고 지운 시각을 적는다. 조건(작성자, 지우지 않음)에 맞는 행이
     * 없으면 그 행을 잠그지도 기다리지도 않는다. 바뀐 행이 하나면 true다.
     */
    boolean softDelete(UUID postId, UUID authorId, Instant now) {
        return jdbc.sql("""
                UPDATE board_posts
                SET title = NULL, body = NULL, request_hash = NULL, edited_at = NULL, deleted_at = :now
                WHERE id = :postId AND author_id = :authorId AND deleted_at IS NULL""")
                        .param("postId", postId)
                        .param("authorId", authorId)
                        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                        .update()
                == 1;
    }

    /**
     * 지우지 않은 글을 저장한 작성 시각 내림차순, 같으면 id 내림차순으로 {@code limit}개까지 읽는다. {@code category}가 있으면
     * 그 분류만, {@code after}가 있으면 그 위치 다음부터다. 경우마다 문장을 따로 두고, 분류는 바인딩 값이 아니라 SQL
     * 상수로 쓴다. 바인딩하면 generic plan이 분류 값을 몰라 최근 글이 한 분류에 몰릴 때 분류 인덱스 대신 최신순 인덱스를 훑으며
     * 거른다(ADR board_posts/01 결정 9).
     */
    List<BoardPost> latest(@Nullable BoardCategory category, @Nullable PostCursor after, int limit) {
        String sql = switch (category) {
            case null -> after == null ? LATEST_FIRST : LATEST_AFTER;
            case RECRUITMENT -> after == null ? RECRUITMENT_FIRST : RECRUITMENT_AFTER;
            case FREE -> after == null ? FREE_FIRST : FREE_AFTER;
        };
        JdbcClient.StatementSpec statement = jdbc.sql(sql).param("limit", limit);
        if (after != null) {
            statement = statement
                    .param("createdAt", OffsetDateTime.ofInstant(after.createdAt(), ZoneOffset.UTC))
                    .param("id", after.id());
        }
        return statement.query(BoardPostStore::livePost).list();
    }

    /**
     * 작성자의 지우지 않은 글 행을 잠그고 읽는다. 조건(작성자, 지우지 않음)에 맞는 행이 없으면 잠그지도 기다리지도 않는다.
     * {@code FOR NO KEY UPDATE}는 키 열을 바꾸지 않는 쓰기라서, 이 행을 가리키는 표의 FK 검사({@code FOR KEY SHARE})를 막지
     * 않는다.
     */
    Optional<BoardPost> lockOwnLive(UUID postId, UUID authorId) {
        return jdbc.sql("""
                SELECT id, author_id, category, title, body, created_at, edited_at
                FROM board_posts
                WHERE id = :postId AND author_id = :authorId AND deleted_at IS NULL
                FOR NO KEY UPDATE""")
                .param("postId", postId)
                .param("authorId", authorId)
                .query(BoardPostStore::livePost)
                .optional();
    }

    /** 잠근 글의 분류·제목·본문과 수정 시각을 바꾼다. 작성 시각, 멱등 키, 내용 해시는 그대로다. */
    void update(UUID postId, PostDraft draft, Instant editedAt) {
        jdbc.sql("""
                UPDATE board_posts
                SET category = :category, title = :title, body = :body, edited_at = :editedAt
                WHERE id = :postId""")
                .param("category", draft.category().name())
                .param("title", draft.title())
                .param("body", draft.body())
                .param("editedAt", OffsetDateTime.ofInstant(editedAt, ZoneOffset.UTC))
                .param("postId", postId)
                .update();
    }

    /** 지우지 않은 글 하나. 지운 글과 없는 글은 비어 있다. */
    Optional<BoardPost> find(UUID postId) {
        return jdbc.sql("""
                SELECT id, author_id, category, title, body, created_at, edited_at
                FROM board_posts WHERE id = :postId AND deleted_at IS NULL""")
                .param("postId", postId)
                .query(BoardPostStore::livePost)
                .optional();
    }

    private static BoardPost livePost(ResultSet rs, int rowNum) throws SQLException {
        return new BoardPost(
                rs.getObject("id", UUID.class),
                rs.getObject("author_id", UUID.class),
                BoardCategory.valueOf(rs.getString("category")),
                rs.getString("title"),
                rs.getString("body"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                instant(rs, "edited_at"));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** 글의 작성자와 지운 시각. 지운 글도 읽는다. 삭제 판정(작성자 204, 남은 사람 403·404)에 쓴다. */
    Optional<PostOwner> owner(UUID postId) {
        return jdbc.sql("SELECT author_id, deleted_at FROM board_posts WHERE id = :postId")
                .param("postId", postId)
                .query((rs, rowNum) -> {
                    OffsetDateTime deletedAt = rs.getObject("deleted_at", OffsetDateTime.class);
                    return new PostOwner(
                            rs.getObject("author_id", UUID.class), deletedAt == null ? null : deletedAt.toInstant());
                })
                .optional();
    }
}
