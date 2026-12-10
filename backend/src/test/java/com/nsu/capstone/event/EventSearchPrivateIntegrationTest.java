package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.application.EventSearchService;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.security.CapturedLogs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("행사 찾기: PRIVATE 행사는 상세 조회가 200인 것만 나온다(15 §2)")
class EventSearchPrivateIntegrationTest extends EventSearchTestBase {

    private final List<String> all = new ArrayList<>();

    private String registerWedding(Map<String, Object> body) throws Exception {
        String id = registeredId(body);
        all.add(id);
        return id;
    }

    private List<String> viewableByDetail(User viewer) throws Exception {
        List<String> viewable = new ArrayList<>();
        for (String id : all) {
            int status = perform("/api/v1/events/" + id, viewer)
                    .andReturn()
                    .getResponse()
                    .getStatus();
            assertThat(status).as(id).isIn(200, 404);
            if (status == 200) {
                viewable.add(id);
            }
        }
        return viewable;
    }

    private void assertListEqualsDetail(User viewer, String as) throws Exception {
        assertThat(foundIds(viewer, "size=100")).as(as).containsExactlyInAnyOrderElementsOf(viewableByDetail(viewer));
    }

    @Test
    @DisplayName("시간대가 다른 행사를 한 요청에서 판정해도 각 행사는 그 시간대의 일정만으로 판정한다")
    void judgesEveryEventWithTheSchedulesOfItsOwnTime() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        String covered = registerWedding(weddingOn("2026-11-07"));
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        registerWedding(weddingOn("2026-11-14"));
        addSchedule(artist, "2026-11-14", "10:00", "12:30", "AVAILABLE");
        String touching = registerWedding(weddingOn("2026-11-21"));
        addSchedule(artist, "2026-11-21", "10:00", "12:30", "AVAILABLE");
        addSchedule(artist, "2026-11-21", "12:30", "14:00", "AVAILABLE");
        registerWedding(weddingOn("2026-11-28"));
        addSchedule(artist, "2026-11-28", "10:00", "12:30", "AVAILABLE");
        addSchedule(artist, "2026-11-28", "12:30", "13:30", "BOOKED");
        String bookedAfter = registerWedding(weddingOn("2026-12-05"));
        addSchedule(artist, "2026-12-05", "10:00", "13:00", "AVAILABLE");
        addSchedule(artist, "2026-12-05", "13:00", "14:00", "BOOKED");
        registerWedding(weddingOn("2026-12-12"));

        assertThat(foundIds(artist)).containsExactly(covered, touching, bookedAfter);
        assertListEqualsDetail(artist, "일정");
    }

    @Test
    @DisplayName("행사·프로필의 조건을 하나씩 바꿔도, 본인확인이 없거나 정지돼도 목록과 상세가 같다")
    void listAndDetailAgreeForEveryViewerAndProfile() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        String base = registerWedding(weddingOn("2026-11-07"));
        Map<String, Object> busan = weddingOn("2026-11-07");
        busan.put("regionCode", "26350");
        registerWedding(busan);
        Map<String, Object> cheap = weddingOn("2026-11-07");
        cheap.put("budgetMin", 100000);
        cheap.put("budgetMax", 200000);
        registerWedding(cheap);
        Map<String, Object> band = weddingOn("2026-11-07");
        band.put("artistType", "BAND");
        registerWedding(band);
        Map<String, Object> rock = weddingOn("2026-11-07");
        rock.put("genres", List.of("ROCK"));
        registerWedding(rock);

        assertThat(foundIds(artist)).containsExactly(base);
        assertListEqualsDetail(artist, "기준");
        for (Profile changed : List.of(
                new Profile().genres("ROCK"),
                new Profile().genres(),
                new Profile().fee(200000, 400000),
                new Profile().fee(1000000, 2000000),
                new Profile().fee(1200000, 2000000),
                new Profile().regions("26"),
                new Profile().regions("11680"),
                new Profile().artistTypes("BAND"),
                new Profile().artistTypes())) {
            saveProfile(artist, changed);
            assertListEqualsDetail(
                    artist, "프로필 " + changed.genres + changed.regionCodes + changed.feeMin + changed.artistTypes);
        }

        User unverified = newUser(UserRole.ARTIST, "unverified@example.com");
        saveProfile(unverified, new Profile());
        addSchedule(unverified, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        User suspended = verifiedArtist("suspended@example.com");
        addSchedule(suspended, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");
        for (User viewer : List.of(unverified, suspended, stranger)) {
            assertThat(foundIds(viewer)).as(viewer.getEmail()).isEmpty();
            assertListEqualsDetail(viewer, viewer.getEmail());
        }
        assertThat(foundIds(partner, "size=100")).hasSize(all.size());
    }

    @Test
    @DisplayName("남의 PRIVATE이 실린 페이지만 그 페이지의 eventIds로 허용 INFO 한 줄을 남기고, 후보별 거부 로그는 없다")
    void logsOneAllowedLinePerPageThatCarriesSomeoneElsesPrivateEvent() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        String first = registerWedding(weddingOn("2026-11-07"));
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        registerWedding(weddingOn("2026-11-14"));
        Map<String, Object> open = startingAt("2026-11-15", "12:00");
        open.put("visibility", "PUBLIC");
        registerWedding(open);
        String second = registerWedding(weddingOn("2026-11-21"));
        addSchedule(artist, "2026-11-21", "10:00", "14:00", "AVAILABLE");

        try (CapturedLogs allowed = CapturedLogs.of(EventSearchService.class);
                CapturedLogs judged = CapturedLogs.of(Class.forName(
                        "com.nsu.capstone.recommendation.eligibility.application.MatchingArtistCanViewPrivateEvent"))) {
            search(artist, "size=1");
            assertThat(allowed.linesStartingWith("PRIVATE 행사 목록"))
                    .containsExactly(
                            "INFO PRIVATE 행사 목록 노출을 허용했다: viewerId=%s, eventIds=[%s]".formatted(artist.getId(), first));
            search(artist);
            assertThat(allowed.linesStartingWith("PRIVATE 행사 목록"))
                    .hasSize(2)
                    .last()
                    .isEqualTo("INFO PRIVATE 행사 목록 노출을 허용했다: viewerId=%s, eventIds=[%s, %s]"
                            .formatted(artist.getId(), first, second));

            search(artist, "visibility=PUBLIC");
            search(partner);
            assertThat(allowed.linesStartingWith("PRIVATE 행사 목록")).hasSize(2);
            assertThat(judged.linesStartingWith("PRIVATE 행사")).isEmpty();
        }
    }

    @Test
    @DisplayName("cursor 페이지가 볼 수 없는 행사를 건너뛰어도 볼 수 있는 행사가 한 번씩 나온다")
    void pagesOnlyOverViewableEvents() throws Exception {
        User artist = verifiedArtist("singer@example.com");
        String first = registerWedding(weddingOn("2026-11-07"));
        addSchedule(artist, "2026-11-07", "10:00", "14:00", "AVAILABLE");
        registerWedding(weddingOn("2026-11-14"));
        String third = registerWedding(weddingOn("2026-11-21"));
        addSchedule(artist, "2026-11-21", "10:00", "14:00", "AVAILABLE");

        var page = json(search(artist, "size=1"));
        assertThat(page.path("items").get(0).path("id").asString()).isEqualTo(first);
        var next = json(
                search(artist, "size=1", "cursor=" + page.path("nextCursor").asString()));
        assertThat(next.path("items").get(0).path("id").asString()).isEqualTo(third);
        assertThat(next.path("nextCursor").isNull()).isTrue();
    }
}
