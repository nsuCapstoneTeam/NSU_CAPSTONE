package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.board.application.BoardCategory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataIntegrityViolationException;

/** API를 거치지 않고 SQL로 직접 넣어도 DB가 잘못된 모양을 막는다(14 게시판 API §8.1, §10 "DB 제약"). */
class BoardPostSchemaIntegrationTest extends BoardPostIntegrationTestBase {

    /** 분류를 더하는 마이그레이션이 그 분류의 부분 인덱스를 빠뜨리지 않게 한다(ADR board_posts/01 "분류를 더할 때"). */
    @Test
    void 목록_인덱스는_최신순_하나와_분류마다_부분_인덱스_하나이고_정의가_글자까지_같다() {
        Map<String, String> latest = jdbcTemplate
                .query(
                        "SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = 'public'"
                                + " AND tablename = 'board_posts' AND indexname LIKE '%\\_latest'",
                        (rs, rowNum) -> Map.entry(rs.getString("indexname"), rs.getString("indexdef")))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<String, String> byCategory = new LinkedHashMap<>();
        for (BoardCategory category : BoardCategory.values()) {
            String name = "idx_board_posts_" + category.name().toLowerCase(Locale.ROOT) + "_latest";
            byCategory.put(
                    name,
                    "CREATE INDEX " + name + " ON public.board_posts USING btree (created_at DESC, id DESC)"
                            + " WHERE ((deleted_at IS NULL) AND ((category)::text = '" + category.name() + "'::text))");
        }

        List<String> names = new ArrayList<>(byCategory.keySet());
        names.add("idx_board_posts_latest");

        assertThat(latest.keySet()).containsExactlyInAnyOrderElementsOf(names);
        assertThat(latest).containsAllEntriesOf(byCategory);
    }

    /** 검색 인덱스(ADR board_posts/03 결정 6). 배포 직전 확인과 롤백 SQL이 같은 두 문자열로 판정한다. */
    @Test
    void 검색_인덱스는_제목과_본문의_trigram_GIN_부분_인덱스_둘이고_정의가_글자까지_같다() {
        Map<String, String> trigram = jdbcTemplate
                .query(
                        "SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = 'public'"
                                + " AND tablename = 'board_posts' AND indexname LIKE '%\\_trgm'",
                        (rs, rowNum) -> Map.entry(rs.getString("indexname"), rs.getString("indexdef")))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        assertThat(trigram)
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "idx_board_posts_title_trgm",
                        "CREATE INDEX idx_board_posts_title_trgm ON public.board_posts USING gin (title gin_trgm_ops)"
                                + " WITH (fastupdate=off) WHERE (deleted_at IS NULL)",
                        "idx_board_posts_body_trgm",
                        "CREATE INDEX idx_board_posts_body_trgm ON public.board_posts USING gin (body gin_trgm_ops)"
                                + " WITH (fastupdate=off) WHERE (deleted_at IS NULL)"));
    }

    /** 이미지의 로케일이 바뀌어 한글 trigram이 비면 한글 검색이 인덱스를 못 쓴다(ADR board_posts/03 "배포 뒤 확인"). */
    @Test
    void 테스트_DB는_한글_trigram을_만든다() {
        List<String> trigrams = jdbcTemplate.queryForList("SELECT unnest(show_trgm('공연장'))", String.class);

        assertThat(trigrams).isNotEmpty();
    }

    /** V36의 CREATE ... IF NOT EXISTS는 이름만 보므로, 끝의 확인이 다른 객체를 거른다(ADR board_posts/03 "잠금과 순서"). */
    @Test
    void V36_끝의_정의_확인은_같은_이름의_다른_객체가_있으면_파일_전체를_되돌린다() throws Exception {
        String migration = searchIndexMigration();
        try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER INDEX idx_board_posts_body_trgm RENAME TO idx_board_posts_body_trgm_old");
                statement.execute("CREATE TABLE other_board_posts (body text)");
                statement.execute(
                        "CREATE INDEX idx_board_posts_body_trgm ON other_board_posts USING gin (body gin_trgm_ops)");

                assertThatThrownBy(() -> statement.execute(migration))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("trigram 인덱스 둘이 V36 정의와 다르다");
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void V36_본문은_정의가_같은_DB에서는_다시_돌려도_지나간다() throws Exception {
        String migration = searchIndexMigration();
        try (Connection connection = jdbcTemplate.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(migration);
            } finally {
                connection.rollback();
            }
        }
    }

    /** 번호가 바뀌어도 찾도록 설명(add_board_post_search_indexes)으로 파일을 고른다. */
    private static String searchIndexMigration() throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/migration/V*__add_board_post_search_indexes.sql");
        assertThat(files).hasSize(1);
        return files[0].getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void 모양이_맞는_글은_들어간다() {
        insertPost(partner, "RECRUITMENT", "송년회 듀오 찾습니다 😀", "첫 줄\n둘째\t줄");

        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 목록_밖의_분류는_CHECK가_거절한다() {
        assertThatThrownBy(() -> insertPost(partner, "NOTICE", "제목", "본문"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_category");
        assertThat(postCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0x01, 0x09, 0x0a, 0x0d, 0x1f, 0x7f, 0x85, 0x9f, 0x2028, 0x2029})
    void 제어_문자나_줄_구분자가_든_제목은_CHECK가_거절한다(int codePoint) {
        String title = "가" + Character.toString(codePoint) + "나";

        assertThatThrownBy(() -> insertPost(partner, "FREE", title, "본문"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_title");
    }

    @Test
    void 공백만_있는_제목은_CHECK가_거절한다() {
        assertThatThrownBy(() -> insertPost(partner, "FREE", "   ", "본문"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_title");
    }

    @ParameterizedTest
    @ValueSource(ints = {0x01, 0x07, 0x0b, 0x0c, 0x0d, 0x1f, 0x7f, 0x85, 0x9f})
    void LF와_TAB_밖의_제어_문자가_든_본문은_CHECK가_거절한다(int codePoint) {
        String body = "가" + Character.toString(codePoint) + "나";

        assertThatThrownBy(() -> insertPost(partner, "FREE", "제목", body))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_body");
    }

    @Test
    void 공백만_있는_본문은_CHECK가_거절한다() {
        assertThatThrownBy(() -> insertPost(partner, "FREE", "제목", "   "))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_body");
    }

    @Test
    void 제목_100자와_본문_3000자는_코드포인트로_세어_이모지도_들어간다() {
        insertPost(partner, "FREE", "😀".repeat(100), "😀".repeat(3000));

        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 대문자이거나_길이가_틀린_내용_해시는_CHECK가_거절한다() {
        assertThatThrownBy(() -> insertWithHash("A".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_request_hash");
        assertThatThrownBy(() -> insertWithHash("a".repeat(63)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_request_hash");
    }

    @Test
    void 지우지_않았는데_제목_본문_해시_중_하나라도_없으면_CHECK가_거절한다() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)"
                                + " VALUES (?, ?, 'FREE', NULL, '본문', now(), ?, ?)",
                        uuidV7Generator.generate(),
                        partner.getId(),
                        java.util.UUID.randomUUID(),
                        HASH))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_deleted_content");
        assertThatThrownBy(() -> insertWithHash(null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_deleted_content");
    }

    @Test
    void 지웠는데_내용이_남은_행은_CHECK가_거절하고_셋_다_비운_행은_들어간다() {
        insertPost(partner, "FREE", "제목", "본문");

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE board_posts SET deleted_at = now()"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_deleted_content");
        assertThatThrownBy(() ->
                        jdbcTemplate.update("UPDATE board_posts SET deleted_at = now(), title = NULL, body = NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_board_posts_deleted_content");

        jdbcTemplate.update(
                "UPDATE board_posts SET deleted_at = now(), title = NULL, body = NULL, request_hash = NULL");

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM board_posts WHERE deleted_at IS NOT NULL AND title IS NULL",
                        Integer.class))
                .isEqualTo(1);
    }

    @Test
    void 같은_작성자의_같은_키로_두_번째_행을_넣으면_유니크가_거절한다() {
        java.util.UUID key = java.util.UUID.randomUUID();
        insertPost(partner, key, "FREE", "제목", "본문");

        assertThatThrownBy(() -> insertPost(partner, key, "FREE", "다른 제목", "다른 본문"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_board_posts_author_idempotency_key");
        assertThat(postCount()).isEqualTo(1);
    }

    @Test
    void 다른_작성자는_같은_키를_쓸_수_있다() {
        java.util.UUID key = java.util.UUID.randomUUID();
        insertPost(partner, key, "FREE", "제목", "본문");
        insertPost(
                newUser(com.nsu.capstone.identity.domain.UserRole.ARTIST, "other@example.com"),
                key,
                "FREE",
                "제목",
                "본문");

        assertThat(postCount()).isEqualTo(2);
    }

    private void insertWithHash(String hash) {
        jdbcTemplate.update(
                "INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)"
                        + " VALUES (?, ?, 'FREE', '제목', '본문', now(), ?, ?)",
                uuidV7Generator.generate(),
                partner.getId(),
                java.util.UUID.randomUUID(),
                hash);
    }

    @Test
    void edited_at은_시간대를_가진_마이크로초_timestamp이고_NULL을_허용하며_기본값이_없다() {
        List<Map<String, Object>> columns = jdbcTemplate.queryForList("""
                SELECT data_type, is_nullable, column_default, datetime_precision
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'board_posts' AND column_name = 'edited_at'""");

        assertThat(columns).hasSize(1);
        assertThat(columns.getFirst())
                .containsEntry("data_type", "timestamp with time zone")
                .containsEntry("is_nullable", "YES")
                .containsEntry("column_default", null)
                .containsEntry("datetime_precision", 6);
    }

    /** 이전 내용을 담을 열이 생기면 실패한다(이력을 남기지 않는 결정, ADR board_posts/02 결정 9). */
    @Test
    void board_posts의_열은_V24의_아홉_열과_edited_at뿐이고_edited_at을_쓰는_CHECK와_인덱스가_없다() {
        List<String> columns = jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'board_posts'""", String.class);
        List<String> constraints = jdbcTemplate.queryForList(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = 'board_posts'::regclass",
                String.class);
        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'board_posts'",
                String.class);

        assertThat(columns)
                .containsExactlyInAnyOrder(
                        "id",
                        "author_id",
                        "category",
                        "title",
                        "body",
                        "created_at",
                        "deleted_at",
                        "idempotency_key",
                        "request_hash",
                        "edited_at");
        assertThat(constraints).noneMatch(definition -> definition.contains("edited_at"));
        assertThat(indexes).noneMatch(definition -> definition.contains("edited_at"));
    }

    @Test
    void 제목_101자와_본문_3001자는_거절한다() {
        assertThatThrownBy(() -> insertPost(partner, "FREE", "😀".repeat(101), "본문"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertPost(partner, "FREE", "제목", "😀".repeat(3001)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(postCount()).isZero();
    }
}
