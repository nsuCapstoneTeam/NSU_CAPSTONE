package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 탈퇴 파기와 행 가드 트리거(ADR profile_image/00 D9, 테스트 기준 W). */
class ProfileImageTriggerIntegrationTest extends ProfileImageIntegrationTestBase {

    @Autowired
    DataSource dataSource;

    @Test
    void 탈퇴하면_이미지_행이_지워지고_키가_삭제_대기열에_들어간다() {
        String key = insertImage(artist);

        changeStatus(artist, "WITHDRAWN");

        assertThat(imageKeys(artist)).isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }

    @Test
    void READ_COMMITTED가_아닌_트랜잭션의_탈퇴는_예외이고_상태와_이미지가_그대로다() throws Exception {
        String key = insertImage(artist);

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                // 아티스트 프로필(V11)·섭외 건 파기(V39)·공연 영상 링크(V41)·증빙 확인 희망 항목 트리거도 같은 검사를 해서, 이 트랜잭션에서만 끄고 이미지 트리거 혼자 막는지 본다
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_artist_profile");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_offers_on_withdrawal");
                statement.execute(
                        "ALTER TABLE users DISABLE TRIGGER trg_users_erase_performance_video_links_on_withdrawal");
                statement.execute(
                        "ALTER TABLE users DISABLE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal");
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED")
                        .hasMessageContaining("repeatable read")
                        .hasMessageContaining("프로필 이미지 파기");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(imageKeys(artist)).containsExactly(key);
    }

    @Test
    void 같은_이름의_임시_표가_있는_연결에서_탈퇴해도_실제_표에서_파기한다() throws Exception {
        String key = insertImage(artist);

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE profile_images (user_id uuid, object_key text)");
                statement.execute("CREATE TEMP TABLE profile_image_deletions"
                        + " (object_key text PRIMARY KEY, due_at timestamptz)");
                statement.execute("INSERT INTO pg_temp.profile_images VALUES ('" + artist.getId() + "', 'temp')");

                statement.executeUpdate(
                        "UPDATE public.users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'");

                assertThat(count(statement, "pg_temp.profile_images"))
                        .as("임시 이미지 표")
                        .isOne();
                assertThat(count(statement, "pg_temp.profile_image_deletions"))
                        .as("임시 대기열")
                        .isZero();
            } finally {
                statement.execute("DROP TABLE IF EXISTS pg_temp.profile_images, pg_temp.profile_image_deletions");
            }
        }

        assertThat(imageKeys(artist)).as("실제 이미지 표").isEmpty();
        assertThat(queuedKeys()).containsExactly(key);
    }

    @Test
    void ACTIVE가_아닌_회원의_이미지_행은_DB가_거절한다() {
        changeStatus(artist, "SUSPENDED");

        assertThatThrownBy(() -> insertImage(artist))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(imageKeys(artist)).isEmpty();
    }

    @Test
    void 이미지_행의_주인을_바꾸는_UPDATE는_DB가_거절한다() {
        String key = insertImage(artist);
        User other = newUser(UserRole.ARTIST, "other-artist@example.com");

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE profile_images SET user_id = ? WHERE user_id = ?", other.getId(), artist.getId()))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        assertThat(imageKeys(artist)).containsExactly(key);
    }

    @Test
    void 정지하면_이미지_행이_그대로다() {
        String key = insertImage(artist);

        changeStatus(artist, "SUSPENDED");

        assertThat(imageKeys(artist)).containsExactly(key);
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 임시_users에_ACTIVE_행을_둔_연결에서도_실제로_정지된_회원의_이미지는_거절한다() throws Exception {
        changeStatus(artist, "SUSPENDED");

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute("CREATE TEMP TABLE users (id uuid, status text)");
                statement.execute("INSERT INTO pg_temp.users VALUES ('" + artist.getId() + "', 'ACTIVE')");

                assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO public.profile_images"
                                + " (user_id, object_key, width, height, byte_size, updated_at) VALUES ('"
                                + artist.getId() + "', '" + newKey() + "', 1, 1, 1, now())"))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            } finally {
                statement.execute("DROP TABLE IF EXISTS pg_temp.users");
            }
        }
    }

    /** 새 함수가 search_path 고정을 빠뜨리면 여기서 걸린다. */
    @Test
    void 이미지_트리거_함수는_모두_search_path를_고정한다() {
        assertThat(jdbcTemplate.queryForList(
                        "SELECT p.proname || ' ' || coalesce(array_to_string(p.proconfig, ';'), '')"
                                + " FROM pg_proc p WHERE p.proname LIKE 'profile\\_image%'",
                        String.class))
                .containsExactlyInAnyOrder(
                        "profile_images_require_active_owner search_path=pg_catalog, pg_temp",
                        "profile_images_keep_owner search_path=pg_catalog, pg_temp",
                        "profile_images_erase_on_withdrawal search_path=pg_catalog, pg_temp");
    }

    private static long count(Statement statement, String table) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
