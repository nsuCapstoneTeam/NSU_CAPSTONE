package com.nsu.capstone.board.application;

import com.nsu.capstone.global.text.LikePattern;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    /** 검색 문장은 목록 문장의 `WHERE` 끝에 조건 하나를 더한 것이다(ADR board_posts/03 "노출과 문장"). */
    private static final String SEARCH_CONDITION =
            " AND (title ILIKE :pattern OR body ILIKE :pattern OR author_id = ANY(:authorIds))";

    private static final String SEARCH_LATEST_FIRST = withSearch(LATEST_FIRST);
    private static final String SEARCH_LATEST_AFTER = withSearch(LATEST_AFTER);
    private static final String SEARCH_RECRUITMENT_FIRST = withSearch(RECRUITMENT_FIRST);
    private static final String SEARCH_RECRUITMENT_AFTER = withSearch(RECRUITMENT_AFTER);
    private static final String SEARCH_FREE_FIRST = withSearch(FREE_FIRST);
    private static final String SEARCH_FREE_AFTER = withSearch(FREE_AFTER);

    private static final String SEARCH_LIFETIME = "10000ms";

    private final JdbcClient jdbc;

    private static String withSearch(String listSql) {
        return listSql.replace("\nORDER BY", SEARCH_CONDITION + "\nORDER BY");
    }

    /**
     * 이 트랜잭션이 잠금 하나를 3초까지만 기다리게 한다. 작성·삭제 트랜잭션이 첫 문장으로 부른다(14 계약 §8.1).
     * {@code SET LOCAL}이라 트랜잭션이 끝나면 풀린다.
     */
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /**
     * 검색 트랜잭션의 첫 두 문장이다. 앱 코드를 사이에 두지 않는다. 물려받은 {@code transaction_timeout} 타이머를 끄고(PostgreSQL은
     * 도는 타이머를 새 값으로 줄이지 않는다), 이때부터 {@code COMMIT} 처리 시작까지 10초를 건다. 문장마다 재는
     * {@code statement_timeout}은 문장 여러 개의 합을 묶지 못한다. 같은 문장에서 {@code plan_cache_mode}도 건다. generic plan은
     * 검색어를 모른 채 최신순 인덱스를 훑으며 거른다(ADR board_posts/03 결정 7).
     */
    void limitSearchLifetime() {
        jdbc.sql("SELECT set_config('transaction_timeout', :zero, true)")
                .param("zero", "0")
                .query(String.class)
                .single();
        jdbc.sql("""
                SELECT set_config('transaction_timeout', :limit, true), set_config('plan_cache_mode', 'force_custom_plan', true)""")
                .param("limit", SEARCH_LIFETIME)
                .query((rs, rowNum) -> rs.getString(1))
                .single();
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
        return read(jdbc.sql(sql), after, limit);
    }

    /**
     * {@link #latest}와 같되 제목·본문이 패턴에 맞거나 작성자가 {@code authorIds}에 든 글만 읽는다(14 §13.4). 작성자 id는 배열
     * 하나로 넘긴다. 펼치면 바인딩 수가 후보 수만큼 늘고 문장 모양이 요청마다 달라진다.
     */
    List<BoardPost> search(
            @Nullable BoardCategory category,
            @Nullable PostCursor after,
            int limit,
            LikePattern pattern,
            Set<UUID> authorIds) {
        String sql = switch (category) {
            case null -> after == null ? SEARCH_LATEST_FIRST : SEARCH_LATEST_AFTER;
            case RECRUITMENT -> after == null ? SEARCH_RECRUITMENT_FIRST : SEARCH_RECRUITMENT_AFTER;
            case FREE -> after == null ? SEARCH_FREE_FIRST : SEARCH_FREE_AFTER;
        };
        return read(
                jdbc.sql(sql).param("pattern", pattern.getValue()).param("authorIds", authorIds.toArray(UUID[]::new)),
                after,
                limit);
    }

    private static List<BoardPost> read(JdbcClient.StatementSpec spec, @Nullable PostCursor after, int limit) {
        JdbcClient.StatementSpec statement = spec.param("limit", limit);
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
