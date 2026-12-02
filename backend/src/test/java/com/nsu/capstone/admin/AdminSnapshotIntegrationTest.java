package com.nsu.capstone.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.admin.artist.application.EvidenceLedgerSource;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.externalaccount.repository.ExternalAccountRepository;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

/** 한 응답의 값은 한 시점에서 읽는다(계약 12 §2). 조회 중간에 다른 트랜잭션이 커밋한 행은 보이지 않는다. */
class AdminSnapshotIntegrationTest extends AdminIntegrationTestBase {

    private static final String SUMMARY = "/api/admin/v1/artists/{artistId}";

    @MockitoSpyBean
    private EvidenceLedgerSource evidenceLedger;

    @MockitoSpyBean
    private ExternalAccountRepository externalAccountRepository;

    private AdminTestKey key;
    private User artist;

    @BeforeEach
    void keyAndArtist() throws Exception {
        key = issueKeyTo("octocat");
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    /** 대상 확인은 JPA가, 증빙은 JdbcClient가 읽는다. 둘이 같은 스냅샷이어야 한다. */
    @Test
    void 요약은_대상을_읽은_뒤_커밋된_증빙을_보지_않는다() throws Exception {
        doAnswer(invocation -> commitElsewhereThenCall(
                        invocation,
                        "INSERT INTO evidence_verifications (id, artist_id, verification_type, verified_at)"
                                + " VALUES (?, ?, 'OFFICIAL_ACTIVITY', now())"))
                .when(evidenceLedger)
                .standing(any());

        adminGet(SUMMARY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidence.length()").value(0));
    }

    @Test
    void 이력의_totalElements는_items를_읽은_시점의_값이다() throws Exception {
        String insert = "INSERT INTO external_account_audit_events (id, artist_id, external_account_id, provider,"
                + " event_type, actor, occurred_at)"
                + " VALUES (?, ?, gen_random_uuid(), 'YOUTUBE', 'CONNECTED', 'ARTIST', now())";
        jdbcTemplate.update(insert, uuidV7Generator.generate(), artist.getId());
        doAnswer(invocation -> commitElsewhereThenCall(invocation, insert))
                .when(externalAccountRepository)
                .countAuditEvents(any());

        adminGet(SUMMARY + "/external-account-events")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    /** 다른 스레드는 이 요청의 트랜잭션을 물려받지 않으므로 바로 커밋된다. */
    private Object commitElsewhereThenCall(InvocationOnMock invocation, String insert) throws Throwable {
        CompletableFuture.runAsync(() -> jdbcTemplate.update(insert, uuidV7Generator.generate(), artist.getId()))
                .get(10, TimeUnit.SECONDS);
        return invocation.callRealMethod();
    }

    private ResultActions adminGet(String path) throws Exception {
        return mockMvc.perform(
                get(path, artist.getId()).with(adminPort()).header(HttpHeaders.AUTHORIZATION, key.bearer()));
    }
}
