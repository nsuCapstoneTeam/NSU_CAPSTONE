package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** 조회 횟수(계약 18 §10 목록 API "조회 횟수"). 항목 수와 관계없이 같은 수의 SQL 문장이다. */
@Import(StatementCountingConfiguration.class)
class SavedArtistListStatementCountIntegrationTest extends SavedArtistIntegrationTestBase {

    @Autowired
    private StatementLog statements;

    @Test
    void 조회_횟수_항목_1개와_100개의_목록이_같은_수의_SQL_문장을_실행한다() throws Exception {
        User otherPartner = newUser(UserRole.EVENT_PARTNER, "other-partner@example.com");
        insertRow(partner, artist);
        for (int i = 0; i < 100; i++) {
            insertRow(otherPartner, newUser(UserRole.ARTIST, "count-" + i + "@example.com"));
        }

        long one = statementsOf(partner, 1);
        long hundred = statementsOf(otherPartner, 100);

        assertThat(one).as("문장을 센다").isPositive();
        assertThat(hundred).isEqualTo(one);
    }

    private long statementsOf(User caller, int items) throws Exception {
        statements.clear();
        list(caller, "size", "100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(items));
        return statements.count();
    }
}
