package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 탈퇴 파기(ADR offers/00 결정 16, "원칙을 지키는 테스트" 8행). 탈퇴한 사람이 보낸 것과 받은 것이 모두 지워진다. */
class OfferWithdrawalTriggerIntegrationTest extends OfferIntegrationTestBase {

    @Autowired
    DataSource dataSource;

    User otherPartner;
    User otherArtist;

    @BeforeEach
    void sendFourOffers() throws Exception {
        otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        UUID partnerEvent = newEvent(partner);
        UUID otherPartnerEvent = newEvent(otherPartner);
        insertOffer(UUID.randomUUID(), partnerEvent, partner, artist, "ARTIST", "SENT");
        insertOffer(UUID.randomUUID(), partnerEvent, partner, otherArtist, "EVENT_PARTNER", "REJECTED");
        insertOffer(UUID.randomUUID(), otherPartnerEvent, otherPartner, artist, "EVENT_PARTNER", "CANCELLED");
        insertOffer(UUID.randomUUID(), otherPartnerEvent, otherPartner, otherArtist, "ARTIST", "SENT");
    }

    @Test
    void 등록자가_탈퇴하면_그_등록자의_섭외_건이_모두_지워지고_다른_행은_그대로다() {
        changeStatus(partner, "WITHDRAWN");

        assertThat(pairs()).containsExactlyInAnyOrder(pair(otherPartner, artist), pair(otherPartner, otherArtist));
    }

    @Test
    void 아티스트가_탈퇴하면_그_아티스트가_보내거나_받은_섭외_건이_모두_지워진다() {
        changeStatus(artist, "WITHDRAWN");

        assertThat(pairs()).containsExactlyInAnyOrder(pair(partner, otherArtist), pair(otherPartner, otherArtist));
    }

    @Test
    void 탈퇴_절차로_아티스트가_탈퇴하면_그_아티스트의_지원과_받은_섭외_요청이_지워지고_다른_아티스트의_섭외_건은_남는다() {
        assertThat(withdrawAccount(artist)).isEqualTo("WITHDRAWN");

        assertThat(pairs()).containsExactlyInAnyOrder(pair(partner, otherArtist), pair(otherPartner, otherArtist));
    }

    @Test
    void 탈퇴_절차로_등록자가_탈퇴하면_그_등록자가_보낸_섭외_요청과_행사에_온_지원이_지워지고_다른_등록자의_섭외_건은_남는다() {
        assertThat(withdrawAccount(partner)).isEqualTo("WITHDRAWN");

        assertThat(pairs()).containsExactlyInAnyOrder(pair(otherPartner, artist), pair(otherPartner, otherArtist));
    }

    @Test
    void 정지하면_섭외_건이_남는다() {
        changeStatus(partner, "SUSPENDED");
        changeStatus(artist, "SUSPENDED");

        assertThat(pairs()).hasSize(4);
    }

    @Test
    void 롤백하면_섭외_건이_남는다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + partner.getId() + "'");
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }

        assertThat(pairs()).hasSize(4);
    }

    @Test
    void READ_COMMITTED가_아닌_트랜잭션에서_탈퇴하면_예외이고_상태와_섭외_건이_그대로다() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement statement = connection.createStatement()) {
                // 다른 탈퇴 트리거도 같은 검사를 해서, 이 트랜잭션에서만 끄고 섭외 건 트리거 혼자 막는지 본다
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_artist_profile");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_withdrawal_delete_audio_url_issuances");
                statement.execute(
                        "ALTER TABLE users DISABLE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_profile_image_on_withdrawal");
                statement.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_saved_artists_on_withdrawal");
                assertThatThrownBy(() -> statement.executeUpdate(
                                "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + partner.getId() + "'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("READ COMMITTED")
                        .hasMessageContaining("섭외 건 파기");
            } finally {
                connection.rollback();
                connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                connection.setAutoCommit(true);
            }
        }

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, partner.getId()))
                .isEqualTo("ACTIVE");
        assertThat(pairs()).hasSize(4);
    }

    @Test
    void 이미_탈퇴한_계정에_탈퇴_절차를_다시_부르면_관심_아티스트보다_섭외_건을_먼저_잠가_트리거와_순서가_같다() throws Exception {
        jdbcTemplate.update(
                "INSERT INTO saved_artists (event_partner_id, artist_id, saved_at) VALUES (?, ?, now())",
                partner.getId(),
                artist.getId());
        UUID heldOffer = jdbcTemplate.queryForObject(
                "SELECT id FROM offers WHERE event_partner_id = ? AND artist_id = ?",
                UUID.class,
                partner.getId(),
                artist.getId());
        List<String> triggers =
                List.of("trg_users_erase_offers_on_withdrawal", "trg_users_erase_saved_artists_on_withdrawal");
        triggers.forEach(trigger -> jdbcTemplate.execute("ALTER TABLE users DISABLE TRIGGER " + trigger));
        try {
            changeStatus(artist, "WITHDRAWN");
        } finally {
            triggers.forEach(trigger -> jdbcTemplate.execute("ALTER TABLE users ENABLE TRIGGER " + trigger));
        }
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (HeldLock offerHolder = new HeldLock("SELECT 1 FROM offers WHERE id = '" + heldOffer + "' FOR UPDATE")) {
            Future<String> withdrawal = executor.submit(() -> withdrawAccount(artist));
            awaitLockWait("withdraw_account");

            assertThatCode(() -> {
                        try (HeldLock savedArtistProbe =
                                new HeldLock("SELECT 1 FROM saved_artists WHERE event_partner_id = '" + partner.getId()
                                        + "' AND artist_id = '" + artist.getId() + "' FOR UPDATE NOWAIT")) {
                            assertThat(savedArtistProbe).isNotNull();
                        }
                    })
                    .as("탈퇴 절차가 섭외 건에서 막힌 동안 관심 아티스트 행은 아직 잠기지 않았다")
                    .doesNotThrowAnyException();

            offerHolder.close();
            assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo("ALREADY_WITHDRAWN");
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
            jdbcTemplate.update("DELETE FROM saved_artists");
        }
    }

    @Test
    void 상태_트리거가_돌지_않고_탈퇴_상태가_된_등록자에_탈퇴_절차를_다시_부르면_그_등록자의_섭외_건이_지워지고_다른_등록자의_섭외_건은_남는다() {
        jdbcTemplate.execute("ALTER TABLE users DISABLE TRIGGER trg_users_erase_offers_on_withdrawal");
        try {
            changeStatus(partner, "WITHDRAWN");
        } finally {
            jdbcTemplate.execute("ALTER TABLE users ENABLE TRIGGER trg_users_erase_offers_on_withdrawal");
        }
        assertThat(pairs()).hasSize(4);

        assertThat(withdrawAccount(partner)).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(pairs()).containsExactlyInAnyOrder(pair(otherPartner, artist), pair(otherPartner, otherArtist));
    }

    private String withdrawAccount(User user) {
        return jdbcTemplate.queryForObject("SELECT withdraw_account(?)", String.class, user.getId());
    }

    private List<String> pairs() {
        return jdbcTemplate.queryForList("SELECT event_partner_id || ' ' || artist_id FROM offers", String.class);
    }

    private static String pair(User eventPartner, User offerArtist) {
        return eventPartner.getId() + " " + offerArtist.getId();
    }
}
