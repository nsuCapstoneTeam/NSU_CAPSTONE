package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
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
                // 아티스트 프로필 트리거(V11)도 같은 검사를 해서, 이 트랜잭션에서만 끄고 이미지 트리거 혼자 막는지 본다
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_artist_profile");
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + artist.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(imageKeys(artist)).containsExactly(key);
    }
}
