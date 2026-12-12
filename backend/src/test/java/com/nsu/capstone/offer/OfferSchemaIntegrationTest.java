package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

/** 섭외 건 표(ADR offers/00 마이그레이션 스케치, "원칙을 지키는 테스트" 9행). 앱을 거치지 않고 SQL로 확인한다. */
class OfferSchemaIntegrationTest extends OfferIntegrationTestBase {

    @Test
    void 지원_한_건을_넣을_수_있다() throws Exception {
        UUID eventId = newEvent();

        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        assertThat(offerRows()).isOne();
    }

    @Test
    void 출연료는_0_이상_10억_이하다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> insertRaw(eventId, "-1", "'m'", "'ARTIST'", "'SENT'", "NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_offers_fee");
        assertThatThrownBy(() -> insertRaw(eventId, "1000000001", "'m'", "'ARTIST'", "'SENT'", "NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_offers_fee");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 메시지는_비어_있거나_1000자를_넘을_수_없다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> insertRaw(eventId, "0", "''", "'ARTIST'", "'SENT'", "NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_offers_message");
        assertThatThrownBy(() -> insertRaw(eventId, "0", "repeat('가', 1001)", "'ARTIST'", "'SENT'", "NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_offers_message");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 끝난_시각은_SENT가_아닐_때만_있다() throws Exception {
        UUID eventId = newEvent();

        withoutTriggers(() -> {
            assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ARTIST'", "'SENT'", "now()"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_offers_closed_at");
            assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ARTIST'", "'CANCELLED'", "NULL"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_offers_closed_at");
        });
        assertThat(offerRows()).isZero();
    }

    @Test
    void 보낸_쪽과_상태는_정해진_값만_가진다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ADMIN'", "'SENT'", "NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_offers_initiator");
        withoutTriggers(
                () -> assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ARTIST'", "'ACCEPTED'", "now()"))
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("ck_offers_status"));
        assertThat(offerRows()).isZero();
    }

    @Test
    void 같은_행사와_아티스트_사이에_SENT는_방향과_관계없이_하나다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT");

        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, partner, artist, "EVENT_PARTNER", "SENT"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("offers_one_sent_per_pair");
        assertThat(offerRows()).isOne();
    }

    @Test
    void 거절된_방향으로는_SENT를_다시_넣을_수_없다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "REJECTED");

        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("offers_no_resend_after_rejection");
        assertThat(offerRows()).isOne();
    }

    @Test
    void 반대_방향과_취소한_방향은_다시_넣을_수_있다() throws Exception {
        UUID eventId = newEvent();
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "CANCELLED");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "CANCELLED");
        insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "REJECTED");

        insertOffer(UUID.randomUUID(), eventId, partner, artist, "EVENT_PARTNER", "SENT");

        assertThat(offerRows()).isEqualTo(4);
    }

    @Test
    void 삽입_가드는_ACTIVE가_아닌_당사자를_거절한다() throws Exception {
        UUID eventId = newEvent();
        changeStatus(artist, "SUSPENDED");

        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");

        changeStatus(artist, "ACTIVE");
        changeStatus(partner, "SUSPENDED");
        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삽입_가드는_역할이_맞지_않는_당사자를_거절한다() throws Exception {
        UUID eventId = newEvent();
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, partner, otherPartner, "ARTIST", "SENT"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삽입_가드는_삭제된_행사를_거절한다() throws Exception {
        UUID eventId = newEvent();
        jdbcTemplate.update("UPDATE events SET deleted_at = now() WHERE id = ?", eventId);

        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, partner, artist, "ARTIST", "SENT"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삽입_가드는_행사의_등록자가_아닌_사람을_등록자로_적은_행을_거절한다() throws Exception {
        UUID eventId = newEvent();
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");

        assertThatThrownBy(() -> insertOffer(UUID.randomUUID(), eventId, otherPartner, artist, "EVENT_PARTNER", "SENT"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삽입_가드는_SENT가_아닌_새_행을_거절한다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ARTIST'", "'CANCELLED'", "now()"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삽입_가드는_끝난_상태인데_닫힌_시각이_없는_새_행도_가드_이름으로_거절한다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ARTIST'", "'CANCELLED'", "NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 삽입_가드는_진행_중인데_닫힌_시각이_있는_새_행도_가드_이름으로_거절한다() throws Exception {
        UUID eventId = newEvent();

        assertThatThrownBy(() -> insertRaw(eventId, "0", "NULL", "'ARTIST'", "'SENT'", "now()"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_insert_guard");
        assertThat(offerRows()).isZero();
    }

    @Test
    void 변경_가드는_보낸_뒤_출연료_메시지_대상_시각을_바꾸지_못하게_한다() throws Exception {
        UUID eventId = newEvent();
        UUID offerId = UUID.randomUUID();
        insertOffer(offerId, eventId, partner, artist, "ARTIST", "SENT");
        User otherArtist = newUser(UserRole.ARTIST, "other-artist@example.com");
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        UUID otherEvent = newEvent(otherPartner);
        String closing = "status = 'REJECTED', closed_at = now(), ";

        for (String set : new String[] {
            closing + "id = '" + UUID.randomUUID() + "'",
            closing + "event_id = '" + otherEvent + "'",
            closing + "event_partner_id = '" + otherPartner.getId() + "'",
            closing + "artist_id = '" + otherArtist.getId() + "'",
            closing + "initiator = 'EVENT_PARTNER'",
            closing + "fee = fee + 1",
            closing + "message = '다른 메시지'",
            closing + "event_revision = event_revision + 1",
            closing + "created_at = created_at + interval '1 minute'",
            "fee = fee + 1",
            "status = 'SENT'"
        }) {
            assertThatThrownBy(() -> jdbcTemplate.update("UPDATE offers SET " + set + " WHERE id = ?", offerId))
                    .as(set)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("offers_update_guard");
        }
    }

    @Test
    void 변경_가드는_끝난_섭외_건을_다시_바꾸지_못하게_한다() throws Exception {
        UUID eventId = newEvent();
        UUID rejected = UUID.randomUUID();
        UUID cancelled = UUID.randomUUID();
        insertOffer(rejected, eventId, partner, artist, "ARTIST", "REJECTED");
        insertOffer(cancelled, eventId, partner, artist, "EVENT_PARTNER", "CANCELLED");

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE offers SET status = 'SENT', closed_at = NULL WHERE id = ?", rejected))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_update_guard");
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE offers SET status = 'REJECTED' WHERE id = ?", cancelled))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_update_guard");
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE offers SET closed_at = closed_at + interval '1 minute' WHERE id = ?", rejected))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_update_guard");
    }

    @Test
    void 변경_가드는_진행_중인_채로_닫힌_시각만_채우는_변경도_가드_이름으로_거절한다() throws Exception {
        UUID sent = UUID.randomUUID();
        insertOffer(sent, newEvent(), partner, artist, "ARTIST", "SENT");

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE offers SET closed_at = now() WHERE id = ?", sent))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_update_guard");
        assertThat(offerStatus(sent)).isEqualTo("SENT");
    }

    @Test
    void 변경_가드는_상태만_끝내고_닫힌_시각을_비워_둔_변경도_가드_이름으로_거절한다() throws Exception {
        UUID sent = UUID.randomUUID();
        insertOffer(sent, newEvent(), partner, artist, "ARTIST", "SENT");

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE offers SET status = 'CANCELLED' WHERE id = ?", sent))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("offers_update_guard");
        assertThat(offerStatus(sent)).isEqualTo("SENT");
    }

    /** 제약 자체를 확인하려고 삽입 가드를 잠시 끈다. 끈 동안 다른 테스트가 같은 표에 쓰지 않는다(클래스 안에서 차례로 돈다). */
    private void withoutTriggers(Runnable check) {
        jdbcTemplate.execute("ALTER TABLE offers DISABLE TRIGGER USER");
        try {
            check.run();
        } finally {
            jdbcTemplate.execute("ALTER TABLE offers ENABLE TRIGGER USER");
        }
    }

    private void insertRaw(UUID eventId, String fee, String message, String initiator, String status, String closedAt) {
        jdbcTemplate.update("INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee,"
                + " message, event_revision, created_at, closed_at) VALUES ('" + UUID.randomUUID() + "', '" + eventId
                + "', '" + partner.getId() + "', '" + artist.getId() + "', " + initiator + ", " + status + ", " + fee
                + ", " + message + ", 0, now(), " + closedAt + ")");
    }
}
