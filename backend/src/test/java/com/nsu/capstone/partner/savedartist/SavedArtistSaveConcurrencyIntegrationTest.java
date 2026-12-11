package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** 동시 저장(계약 18 §10 "동시 저장(상한)", "동시 저장(같은 쌍)", §6.3 표). 회차마다 새 EVENT_PARTNER로 요청 한도를 피한다. */
class SavedArtistSaveConcurrencyIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 동시_저장_상한_보이는_99명에서_다른_두_명을_동시에_저장하면_하나는_204_하나는_409이고_100명이다() throws Exception {
        List<User> saved = new ArrayList<>();
        for (int i = 0; i < 99; i++) {
            saved.add(newUser(UserRole.ARTIST, "saved-" + i + "@example.com"));
        }
        User first = newUser(UserRole.ARTIST, "first@example.com");
        User second = newUser(UserRole.ARTIST, "second@example.com");

        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                User eventPartner = newUser(UserRole.EVENT_PARTNER, "partner-" + round + "@example.com");
                for (User each : saved) {
                    insertRow(eventPartner, each);
                }
                CyclicBarrier start = new CyclicBarrier(2);

                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> status : requests.invokeAll(
                        List.of(saveAfter(start, eventPartner, first), saveAfter(start, eventPartner, second)))) {
                    statuses.add(status.get(WAIT_SECONDS, TimeUnit.SECONDS));
                }

                assertThat(statuses).as("%d회차", round).containsExactlyInAnyOrder(204, 409);
                assertThat(rows(eventPartner)).as("%d회차", round).isEqualTo(100);
            }
        }
    }

    @Test
    void 동시_저장_같은_쌍_같은_아티스트를_동시에_저장하면_둘_다_204이고_행은_하나다() throws Exception {
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                User eventPartner = newUser(UserRole.EVENT_PARTNER, "partner-" + round + "@example.com");
                CyclicBarrier start = new CyclicBarrier(2);

                for (Future<Integer> status : requests.invokeAll(
                        List.of(saveAfter(start, eventPartner, artist), saveAfter(start, eventPartner, artist)))) {
                    assertThat(status.get(WAIT_SECONDS, TimeUnit.SECONDS))
                            .as("%d회차", round)
                            .isEqualTo(204);
                }
                assertThat(rows(eventPartner)).as("%d회차", round).isOne();
            }
        }
    }

    private Callable<Integer> saveAfter(CyclicBarrier start, User eventPartner, User target) {
        return () -> {
            start.await(WAIT_SECONDS, TimeUnit.SECONDS);
            return save(eventPartner, target).andReturn().getResponse().getStatus();
        };
    }
}
