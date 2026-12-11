package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * 저장과 탈퇴 겹침(계약 18 §10 "저장과 탈퇴 겹침", §6.3 표). 어느 쪽이 먼저 잠금을 잡아도 교착 없이 끝나고 탈퇴한 사용자의 저장 행이 남지 않는다.
 * 저장은 잠금 하나를 3초까지만 기다리므로 기다리게 한 뒤 바로 푼다.
 */
class SavedArtistSaveWithdrawalIntegrationTest extends SavedArtistIntegrationTestBase {

    private static final String CALLER_LOCK = "SELECT role FROM users WHERE id";
    private static final String TARGET_LOCK = "role = 'ARTIST' AND status = 'ACTIVE' FOR SHARE";
    private static final String PARTNER_LOCK = "SELECT pg_advisory_xact_lock";

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopThreads() {
        executor.shutdownNow();
    }

    @Test
    void 저장과_탈퇴_겹침_EVENT_PARTNER_탈퇴가_먼저_잡으면_저장은_기다린_뒤_ACCESS_DENIED이고_행이_없다() throws Exception {
        assertWithdrawalFirst(partner, CALLER_LOCK, 403, "ACCESS_DENIED");
    }

    @Test
    void 저장과_탈퇴_겹침_아티스트_탈퇴가_먼저_잡으면_저장은_기다린_뒤_ARTIST_NOT_FOUND이고_행이_없다() throws Exception {
        assertWithdrawalFirst(artist, TARGET_LOCK, 404, "ARTIST_NOT_FOUND");
    }

    @Test
    void 저장과_탈퇴_겹침_저장이_먼저_잡으면_EVENT_PARTNER_탈퇴는_저장의_커밋을_기다린_뒤_행을_지운다() throws Exception {
        assertSaveFirst(partner);
    }

    @Test
    void 저장과_탈퇴_겹침_저장이_먼저_잡으면_아티스트_탈퇴는_저장의_커밋을_기다린_뒤_행을_지운다() throws Exception {
        assertSaveFirst(artist);
    }

    private void assertWithdrawalFirst(User withdrawing, String saveWaitsAt, int status, String code) throws Exception {
        Future<MockHttpServletResponse> saving;
        try (HeldLock withdrawal = new HeldLock(withdraw(withdrawing))) {
            saving = startSave();
            awaitLockWait(saveWaitsAt);
            withdrawal.commit();
        }

        MockHttpServletResponse response = saving.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(code(response)).isEqualTo(code);
        assertThat(rows(partner)).isZero();
    }

    private void assertSaveFirst(User withdrawing) throws Exception {
        Future<MockHttpServletResponse> saving;
        Future<Integer> withdrawal;
        // 저장이 두 users 행을 FOR SHARE로 잡은 뒤 EVENT_PARTNER별 잠금 앞에서 멈추게 한다
        try (HeldLock partnerLock = new HeldLock(
                "SELECT pg_advisory_xact_lock(hashtextextended('saved_artists:' || '" + partner.getId() + "', 0))")) {
            saving = startSave();
            awaitLockWait(PARTNER_LOCK);
            withdrawal = executor.submit(() -> {
                try (Connection connection = dataSource.getConnection();
                        Statement statement = connection.createStatement()) {
                    return statement.executeUpdate(withdraw(withdrawing));
                }
            });
            awaitLockWait("UPDATE users SET status = 'WITHDRAWN'");
        }

        assertThat(saving.get(WAIT_SECONDS, TimeUnit.SECONDS).getStatus()).isEqualTo(204);
        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(rows(partner)).isZero();
    }

    private Future<MockHttpServletResponse> startSave() {
        return executor.submit(() -> save(partner, artist).andReturn().getResponse());
    }

    private String code(MockHttpServletResponse response) throws Exception {
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        return body.get("code").asString();
    }

    private static String withdraw(User user) {
        return "UPDATE users SET status = 'WITHDRAWN' WHERE id = '" + user.getId() + "'";
    }
}
