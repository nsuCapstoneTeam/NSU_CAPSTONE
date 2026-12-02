package com.nsu.capstone.recommendation.eligibility.application;

import static com.nsu.capstone.event.EventContentFixtures.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nsu.capstone.event.domain.ArtistType;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistProfile;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleStatus;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 03 행사 API §4의 예: 서울 강남구의 토요일 12:00~13:00 결혼식 PRIVATE 행사와 조건에 맞는 기준 아티스트. */
class MatchingArtistCanViewPrivateEventTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-18T01:00:00Z"), ZoneId.of("Asia/Seoul"));

    private final UUID viewer = UUID.randomUUID();
    private final IdentityVerifications identity = mock(IdentityVerifications.class);

    private boolean verified = true;
    private ArtistType eventArtistType = null;
    private ArtistProfile profile = profile(Set.of("11"), 300_000L, Set.of(), Set.of(Genre.BALLAD));
    private List<ScheduleSlot> slots = List.of(slot(10, 0, 14, 0, ScheduleStatus.AVAILABLE));

    @Test
    void 조건을_모두_만족하면_본다() {
        assertThat(judge()).isTrue();
    }

    @Test
    void 실명_본인확인이_없으면_보지_못한다() {
        verified = false;

        assertThat(judge()).isFalse();
    }

    @Test
    void 프로필이_없으면_보지_못한다() {
        profile = null;

        assertThat(judge()).isFalse();
    }

    @Test
    void 장르가_하나도_겹치지_않으면_보지_못한다() {
        profile = profile(Set.of("11"), 300_000L, Set.of(), Set.of(Genre.ROCK));

        assertThat(judge()).isFalse();
    }

    private boolean judge() {
        when(identity.isVerifiedArtist(viewer)).thenReturn(verified);
        MatchingArtistCanViewPrivateEvent seat = new MatchingArtistCanViewPrivateEvent(
                identity,
                ids -> profile == null ? Map.of() : Map.of(viewer, profile),
                (ids, from, to) -> slots.isEmpty() ? Map.of() : Map.of(viewer, slots));
        return seat.canView(event(), viewer);
    }

    private Event event() {
        return Event.register(
                UUID.randomUUID(),
                UUID.randomUUID(),
                with(b -> {
                    b.visibility = Visibility.PRIVATE;
                    b.start = LocalDateTime.of(2026, 11, 7, 12, 0);
                    b.end = LocalDateTime.of(2026, 11, 7, 13, 0);
                    b.genres = List.of(Genre.BALLAD, Genre.ACOUSTIC);
                    b.regionCode = "11680";
                    b.artistType = eventArtistType;
                    b.budgetMin = 500_000;
                    b.budgetMax = 1_000_000;
                }),
                CLOCK);
    }

    private static ArtistProfile profile(
            Set<String> regions, Long feeMin, Set<ArtistType> types, Set<Genre> genres) {
        return new ArtistProfile(regions, feeMin, types, genres);
    }

    private static ScheduleSlot slot(int fromHour, int fromMinute, int toHour, int toMinute, ScheduleStatus status) {
        return new ScheduleSlot(
                LocalDateTime.of(2026, 11, 7, fromHour, fromMinute),
                LocalDateTime.of(2026, 11, 7, toHour, toMinute),
                status);
    }
}
