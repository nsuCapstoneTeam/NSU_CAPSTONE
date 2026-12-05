package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** AI로 보내기 전 확인(ADR music_upload/06 §5·§6) */
class RegistrationSendGateIntegrationTest extends EventIntegrationTestBase {

    private static final RegistrationSendGate.Budgets BUDGETS = new RegistrationSendGate.Budgets(
            Duration.ofSeconds(60), Duration.ofSeconds(120), Duration.ofSeconds(60), Duration.ofMinutes(5));

    private static final RegistrationSendGate.GateResult ALLOWED =
            new RegistrationSendGate.GateResult.Allowed(Optional.empty());

    private static final RegistrationSendGate.GateResult BLOCKED = new RegistrationSendGate.GateResult.Blocked();

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID musicId;

    private ClaimedRevision claimed;

    @BeforeEach
    void claimSong() {
        UUID artistId =
                newUser(UserRole.ARTIST, "registration-gate@example.com").getId();
        musicId = RegistrationFixtures.processingSong(jdbcTemplate, artistId);
        claimed = new AudioRegistrationTable(
                        jdbc,
                        transactionManager,
                        gate().eligibleSql(),
                        1,
                        Duration.ofMinutes(10),
                        Duration.ofMinutes(1),
                        Duration.ofHours(1))
                .claim(1)
                .getFirst();
    }

    @Test
    void GET은_점유가_맞고_남은_시간이_충분하며_곡이_자격이_있을_때만_허락한다() {
        RegistrationSendGate gate = gate();
        assertThat(gate.checkRegister(claimed, RegistrationSendGate.Call.GET)).isEqualTo(ALLOWED);
        assertThat(new RegistrationSendGate(jdbc, BUDGETS).checkRegister(claimed, RegistrationSendGate.Call.GET))
                .isEqualTo(BLOCKED);

        setAttempt("lease_token = gen_random_uuid()");
        assertThat(gate.checkRegister(claimed, RegistrationSendGate.Call.GET)).isEqualTo(BLOCKED);
        jdbc.sql(
                        "UPDATE music_audio_registrations SET lease_token = :token, lease_until = now() + interval '50 seconds'")
                .param("token", claimed.leaseToken())
                .update();
        assertThat(gate.checkRegister(claimed, RegistrationSendGate.Call.GET)).isEqualTo(BLOCKED);
        setAttempt("lease_until = now() + interval '10 minutes'");
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", musicId);
        assertThat(gate.checkRegister(claimed, RegistrationSendGate.Call.GET)).isEqualTo(BLOCKED);
    }

    private RegistrationSendGate gate() {
        return new RegistrationSendGate(jdbc, BUDGETS, "SELECT id FROM users");
    }

    private void setAttempt(String assignments) {
        jdbcTemplate.update("UPDATE music_audio_registrations SET " + assignments + " WHERE music_id = ?", musicId);
    }

    @Test
    void PUT_게이트는_허락하는_같은_문장에서_AI_처리_중_기한을_늘리고_바꾸기_전_값과_쓴_값을_준다() {
        RegistrationSendGate.BusyMark first = putMark();

        assertThat(first.previous()).isEmpty();
        assertThat(first.marked()).isEqualTo(busyUntil());
        assertThat(secondsAfterUpdate()).isEqualTo(420L);

        setAttempt("ai_busy_until = now() + interval '1 hour'");
        OffsetDateTime longer = busyUntil();
        assertThat(putMark()).isEqualTo(new RegistrationSendGate.BusyMark(Optional.of(longer), longer));

        setAttempt("ai_busy_until = NULL");
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?", musicId);
        assertThat(gate().checkRegister(claimed, RegistrationSendGate.Call.PUT)).isEqualTo(BLOCKED);
        assertThat(busyUntil()).isNull();
    }

    private RegistrationSendGate.BusyMark putMark() {
        RegistrationSendGate.GateResult result = gate().checkRegister(claimed, RegistrationSendGate.Call.PUT);
        return ((RegistrationSendGate.GateResult.Allowed) result).mark().orElseThrow();
    }

    private OffsetDateTime busyUntil() {
        return jdbc.sql("SELECT ai_busy_until FROM music_audio_registrations WHERE music_id = :musicId")
                .param("musicId", musicId)
                .query((rs, rowNum) -> Optional.ofNullable(rs.getObject(1, OffsetDateTime.class)))
                .single()
                .orElse(null);
    }

    /** 표시를 기록한 시각부터 잰 길이라 조회가 늦어도 같다. */
    private long secondsAfterUpdate() {
        return jdbcTemplate.queryForObject(
                "SELECT CAST(extract(epoch FROM ai_busy_until - updated_at) AS bigint) FROM music_audio_registrations",
                Long.class);
    }

    @Test
    void 점유가_만료되면_토큰이_그대로여도_AI_처리_중_기한을_늘리지_않는다() {
        setAttempt("lease_until = now() - interval '1 second'");

        gate().holdBusy(claimed);

        assertThat(busyUntil()).isNull();
    }

    @Test
    void 확인_문장이_실패하면_허락하지도_막지도_않고_알_수_없다고_답한다() {
        RegistrationSendGate broken = new RegistrationSendGate(jdbc, BUDGETS, "SELECT missing_column FROM users");

        for (RegistrationSendGate.Call call : RegistrationSendGate.Call.values()) {
            assertThat(broken.checkRegister(claimed, call)).isEqualTo(new RegistrationSendGate.GateResult.Unknown());
        }
    }
}
