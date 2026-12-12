package com.nsu.capstone.partner.savedartist;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// 한도를 확인하는 테스트(SavedArtistRequestLimitIntegrationTest)만 출시 값을 다시 적는다
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.saved-artist.capacity=1000",
            "user-request-limit.budgets.saved-artist.refill-every=PT1S"
        })
abstract class SavedArtistIntegrationTestBase extends EventIntegrationTestBase {

    static final String PATH = "/api/v1/me/saved-artists";

    /** 다른 스레드나 연결을 기다리는 테스트의 상한(초) */
    static final long WAIT_SECONDS = 10;

    @Autowired
    DataSource dataSource;

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 저장 행이 users를 참조하므로 다른 테스트 클래스의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteSavedArtists() {
        jdbcTemplate.update("DELETE FROM saved_artists");
    }

    /** 운영자 SQL처럼 앱을 거치지 않고 한 행을 넣는다. */
    void insertRow(User eventPartner, User savedArtist) {
        jdbcTemplate.update(
                "INSERT INTO saved_artists (event_partner_id, artist_id, saved_at) VALUES (?, ?, now())",
                eventPartner.getId(),
                savedArtist.getId());
    }

    long rows(User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM saved_artists WHERE event_partner_id = ? OR artist_id = ?",
                Long.class,
                user.getId(),
                user.getId());
    }

    void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    /** PostgreSQL uuid 순서를 정하려고 id를 직접 고른 사용자 */
    User newUserWithId(UserRole role, String id, String email) {
        UUID uuid = UUID.fromString(id);
        return userRepository.saveAndFlush(
                role == UserRole.ARTIST
                        ? User.createArtist(uuid, email, "hash", "01011112222")
                        : User.createEventPartner(uuid, email, "hash", "01011112222"));
    }

    /** 쿼리 파라미터는 이름, 값 순서로 준다. */
    ResultActions list(User caller, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(PATH).header("Authorization", bearer(caller));
        for (int i = 0; i < params.length; i += 2) {
            request.queryParam(params[i], params[i + 1]);
        }
        return mockMvc.perform(request);
    }

    ResultActions save(User caller, String artistId) throws Exception {
        return mockMvc.perform(put(PATH + "/" + artistId).header("Authorization", bearer(caller)));
    }

    ResultActions save(User caller, User savedArtist) throws Exception {
        return save(caller, savedArtist.getId().toString());
    }

    ResultActions remove(User caller, String artistId) throws Exception {
        return mockMvc.perform(delete(PATH + "/" + artistId).header("Authorization", bearer(caller)));
    }

    ResultActions remove(User caller, User savedArtist) throws Exception {
        return remove(caller, savedArtist.getId().toString());
    }

    /**
     * 이 DB의 기본 격리 수준을 바꾸고, 풀의 연결을 새로 열게 한다.
     *
     * <p>연결을 모두 빌린 뒤에 비운다. 바로 비우면 바꾸기 전 설정으로 만들던 연결이 비운 뒤에 풀에 들어와 남아, 다음 테스트가 바뀐 격리 수준을 물려받는다.
     */
    void useDefaultIsolation(String setting) throws SQLException {
        String database = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        jdbcTemplate.execute("ALTER DATABASE \"" + database + "\" SET default_transaction_isolation " + setting);
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Connection> borrowed = new ArrayList<>();
        try {
            while (borrowed.size() < pool.getMaximumPoolSize()) {
                borrowed.add(pool.getConnection());
            }
            pool.getHikariPoolMXBean().softEvictConnections();
        } finally {
            for (Connection connection : borrowed) {
                connection.close();
            }
        }
    }

    /** 이 문장 조각을 가진 연결이 잠금을 기다리는 상태가 될 때까지 기다린다. 잠깐 자는 것으로 순서를 가정하지 않는다. */
    void awaitLockWait(String queryFragment) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    "%" + queryFragment + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 문장이 없다: " + queryFragment);
    }

    /** 다른 연결이 문장을 실행한 채 커밋하지 않는다. {@link #commit()}은 커밋, {@link #close()}는 롤백해서 잠금을 푼다. */
    final class HeldLock implements AutoCloseable {

        private final Connection connection;

        HeldLock(String... statements) throws SQLException {
            connection = dataSource.getConnection();
            try {
                connection.setAutoCommit(false);
                for (String sql : statements) {
                    execute(sql);
                }
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                connection.close();
                throw exception;
            }
        }

        void execute(String sql) throws SQLException {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        /** 결과 행 수를 센다. */
        int countRows(String sql) throws SQLException {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery(sql)) {
                int count = 0;
                while (rows.next()) {
                    count++;
                }
                return count;
            }
        }

        void commit() throws SQLException {
            connection.commit();
        }

        /** 두 번 불러도 된다. 기다리는 쪽을 먼저 풀려고 블록 안에서 닫는 테스트가 있다. */
        @Override
        public void close() throws SQLException {
            if (connection.isClosed()) {
                return;
            }
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
