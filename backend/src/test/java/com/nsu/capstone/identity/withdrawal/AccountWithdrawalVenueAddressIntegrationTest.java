package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 행사 장소 주소 {@code events.venue_address}의 파기(ADR event_management/09 결정 7, authentication/02 D8). */
@DisplayName("탈퇴: 행사 장소 주소")
class AccountWithdrawalVenueAddressIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    private static final String ADDRESS = "서울 강남구 테헤란로 152";

    private long eventsWithAddress(User owner) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM events WHERE event_partner_id = ? AND venue_address IS NOT NULL",
                Long.class,
                owner.getId());
    }

    private void giveAddresses(User owner) {
        jdbcTemplate.update("UPDATE events SET venue_address = ? WHERE event_partner_id = ?", ADDRESS, owner.getId());
    }

    @Test
    @DisplayName("행사 담당자가 탈퇴하면 살아 있는 행사와 이미 지운 행사의 주소가 모두 NULL이다")
    void withdrawalClearsTheAddressOfLiveAndDeletedEvents() {
        User owner = seededEventPartner("owner");
        User other = seededEventPartner("other-owner");
        giveAddresses(owner);
        giveAddresses(other);
        assertThat(eventsWithAddress(owner)).as("실행 전: 살아 있는 행사와 지운 행사").isEqualTo(2);

        assertThat(withdraw(owner.getId())).isEqualTo("WITHDRAWN");

        assertThat(eventsWithAddress(owner)).isZero();
        assertThat(eventsWithAddress(other)).as("다른 회원의 행사 주소는 그대로다").isEqualTo(2);
    }

    @Test
    @DisplayName("이미 탈퇴한 계정에 주소만 남아 있으면 다시 불러 지운다")
    void callingAgainClearsALeftoverAddress() {
        User owner = seededEventPartner("owner");
        withdraw(owner.getId());
        giveAddresses(owner);
        assertThat(eventsWithAddress(owner)).isEqualTo(2);

        assertThat(withdraw(owner.getId())).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(eventsWithAddress(owner)).isZero();
    }

    @Test
    @DisplayName("상태만 WITHDRAWN으로 바뀌고 주소가 남은 계정도 다시 부르면 지운다")
    void statusOnlyWithdrawnAccountLosesTheAddress() {
        User owner = seededEventPartner("owner");
        giveAddresses(owner);
        changeStatus(owner, "WITHDRAWN");

        assertThat(withdraw(owner.getId())).isEqualTo("ALREADY_WITHDRAWN");

        assertThat(eventsWithAddress(owner)).isZero();
        UUID any = jdbcTemplate.queryForObject(
                "SELECT id FROM events WHERE event_partner_id = ? LIMIT 1", UUID.class, owner.getId());
        assertThat(any).isNotNull();
    }
}
