package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@Import(StatementCountingConfiguration.class)
@DisplayName("행사 찾기: SQL 문장 수는 판정할 행사 수와 페이지 크기에 따라 늘지 않는다(15 §11 \"문장 수\")")
class EventSearchStatementCountIntegrationTest extends EventSearchTestBase {

    @Autowired
    StatementLog statementLog;

    @Test
    @DisplayName("후보 0·1·50건, size 1·20에서 문장 수가 같고 7개 이하다")
    void sendsTheSameStatementsForAnyNumberOfCandidates() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        registeredId(startingAt("2026-11-06", "12:00"));
        // 첫 요청에서만 생기는 준비 작업이 세는 값에 섞이지 않게 한 번 불러 둔다
        foundIds(artist);
        List<Long> counts = new ArrayList<>(countsForBothSizes(artist));

        registerWeddings(artist, 0, 1);
        counts.addAll(countsForBothSizes(artist));
        registerWeddings(artist, 1, 50);
        counts.addAll(countsForBothSizes(artist));

        assertThat(counts).hasSize(6).containsOnly(counts.getFirst());
        assertThat(counts.getFirst()).isBetween(1L, 7L);
    }

    private List<Long> countsForBothSizes(User artist) throws Exception {
        List<Long> counts = new ArrayList<>();
        for (String size : List.of("size=1", "size=20")) {
            statementLog.clear();
            List<String> found = foundIds(artist, "regionCode=11", size);
            counts.add(statementLog.countContaining(""));
            assertThat(found).isNotEmpty();
        }
        return counts;
    }

    /** 아티스트가 볼 수 있는 PRIVATE 행사를 하루에 하나씩 더한다. */
    private void registerWeddings(User artist, int from, int to) throws Exception {
        for (int day = from; day < to; day++) {
            String date = LocalDate.of(2026, 11, 7).plusDays(day).toString();
            registeredId(weddingOn(date));
            addSchedule(artist, date, "10:00", "14:00", "AVAILABLE");
        }
    }
}
