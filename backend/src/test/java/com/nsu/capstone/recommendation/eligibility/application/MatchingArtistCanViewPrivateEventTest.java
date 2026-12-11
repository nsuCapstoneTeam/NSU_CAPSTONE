package com.nsu.capstone.recommendation.eligibility.application;

import static com.nsu.capstone.event.EventContentFixtures.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nsu.capstone.event.domain.ArtistType;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.recommendation.EligibilityInput;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.security.CapturedLogs;
import com.nsu.capstone.music.domain.RightsBasis;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistAccount;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistProfile;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleStatus;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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

    /** 기준에서 한 가지만 바꾼 경우. 앞의 목록은 03 행사 API §4의 예시 표이고 뒤는 ADR event_management/06의 테스트 표다. */
    private record Case(
            String change, ArtistProfile profile, List<ScheduleSlot> slots, ArtistType eventType, boolean viewable) {

        @Override
        public String toString() {
            return change;
        }
    }

    private static final ArtistProfile BASE = profile(Set.of("11"), 300_000L, Set.of(), Set.of(Genre.BALLAD));
    private static final List<ScheduleSlot> ALL_DAY = List.of(slot(10, 0, 14, 0, ScheduleStatus.AVAILABLE));

    private static Case fee(long feeMin, boolean viewable) {
        return new Case(
                "출연료 최소 " + feeMin, profile(Set.of("11"), feeMin, Set.of(), BASE.genres()), ALL_DAY, null, viewable);
    }

    private static Case region(String code, boolean viewable) {
        return new Case(
                "공연 가능 지역 " + code, profile(Set.of(code), 300_000L, Set.of(), BASE.genres()), ALL_DAY, null, viewable);
    }

    private static Case schedule(String change, boolean viewable, ScheduleSlot... slots) {
        return new Case(change, BASE, List.of(slots), null, viewable);
    }

    private static Case genres(Set<Genre> genres, boolean viewable) {
        return new Case("장르 " + genres, profile(Set.of("11"), 300_000L, Set.of(), genres), ALL_DAY, null, viewable);
    }

    static List<Case> cases() {
        ScheduleSlot morning = slot(10, 0, 12, 30, ScheduleStatus.AVAILABLE);
        return List.of(
                new Case("바꾼 것 없음", BASE, ALL_DAY, null, true),
                genres(Set.of(Genre.ROCK), false),
                genres(Set.of(), false),
                fee(200_000, true),
                fee(1_000_000, true),
                fee(1_200_000, false),
                schedule("10:00~12:30 AVAILABLE만", false, morning),
                schedule("맞닿은 AVAILABLE 두 개", true, morning, slot(12, 30, 14, 0, ScheduleStatus.AVAILABLE)),
                schedule("12:30~13:30 BOOKED", false, morning, slot(12, 30, 13, 30, ScheduleStatus.BOOKED)),
                schedule(
                        "끝이 맞닿기만 한 BOOKED",
                        true,
                        slot(10, 0, 13, 0, ScheduleStatus.AVAILABLE),
                        slot(13, 0, 14, 0, ScheduleStatus.BOOKED)),
                schedule("겹치는 HOLD", false, ALL_DAY.getFirst(), slot(12, 30, 13, 30, ScheduleStatus.HOLD)),
                schedule("겹치는 UNAVAILABLE", false, ALL_DAY.getFirst(), slot(11, 0, 12, 1, ScheduleStatus.UNAVAILABLE)),
                schedule("일정 없음", false),
                region("26", false),
                region("11680", true),
                new Case("프로필 없음", null, ALL_DAY, null, false),
                new Case("공연 가능 지역 미입력", profile(Set.of(), 300_000L, Set.of(), BASE.genres()), ALL_DAY, null, false),
                new Case("출연료 미입력", profile(Set.of("11"), null, Set.of(), BASE.genres()), ALL_DAY, null, false),
                new Case("행사가 정한 공연 형태를 입력하지 않음", BASE, ALL_DAY, ArtistType.BAND, false),
                new Case(
                        "행사가 정한 공연 형태가 프로필에 없음",
                        profile(Set.of("11"), 300_000L, Set.of(ArtistType.SOLO), BASE.genres()),
                        ALL_DAY,
                        ArtistType.BAND,
                        false),
                new Case(
                        "행사가 정한 공연 형태가 프로필에 있음",
                        profile(Set.of("11"), 300_000L, Set.of(ArtistType.BAND), BASE.genres()),
                        ALL_DAY,
                        ArtistType.BAND,
                        true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void 계약의_예시마다_결과가_같다(Case example) {
        apply(example);

        assertThat(judge()).isEqualTo(example.viewable());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void 장르와_본인확인을_뺀_아티스트_조건은_추천_Eligibility와_결과가_같다(Case example) {
        apply(example);
        if (profile != null) {
            profile = profile(
                    profile.performableRegionCodes(), profile.feeMin(), profile.performanceTypes(), BASE.genres());
        }

        boolean recommendable = !filter(new SimpleMeterRegistry())
                .filter(EligibilityInput.of(event()), List.of(candidate()))
                .isEmpty();

        assertThat(judge()).isEqualTo(recommendable);
    }

    @Test
    void 허용하면_판정은_로그를_남기지_않는다() {
        try (CapturedLogs logs = CapturedLogs.of(MatchingArtistCanViewPrivateEvent.class)) {
            judge();

            assertThat(logs.linesStartingWith("PRIVATE 행사 열람을")).isEmpty();
        }
    }

    @Test
    void 열람_판정은_추천_지표를_바꾸지_않는다() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        filter(meters);

        judge();
        profile = null;
        judge();

        assertThat(meters.getMeters())
                .allSatisfy(meter -> assertThat(((Counter) meter).count()).isZero());
    }

    @Test
    void 실명_본인확인에서_떨어지면_프로필과_일정을_읽지_않는다() {
        ArtistProfileReader profiles = mock(ArtistProfileReader.class);
        ArtistScheduleReader schedules = mock(ArtistScheduleReader.class);
        when(identity.isVerifiedArtist(viewer)).thenReturn(false);

        new MatchingArtistCanViewPrivateEvent(identity, profiles, schedules).canView(event(), viewer);

        verifyNoInteractions(profiles, schedules);
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("rejections")
    void 거부하면_처음_실패한_조건_하나만_INFO로_남긴다(Case example, String reason) {
        apply(example);
        verified = !reason.equals("NOT_VERIFIED_ARTIST");

        try (CapturedLogs logs = CapturedLogs.of(MatchingArtistCanViewPrivateEvent.class)) {
            Event event = event();
            judge(event);

            assertThat(logs.linesStartingWith("PRIVATE 행사 열람을"))
                    .containsExactly("INFO PRIVATE 행사 열람을 거부했다: eventId=%s, viewerId=%s, reason=%s"
                            .formatted(event.getId(), viewer, reason));
        }
    }

    static List<Arguments> rejections() {
        return List.of(
                arguments(named("바꾼 것 없음"), "NOT_VERIFIED_ARTIST"),
                arguments(named("프로필 없음"), "PROFILE_MISSING"),
                arguments(named("출연료 미입력"), "PROFILE_INCOMPLETE"),
                arguments(named("12:30~13:30 BOOKED"), "SCHEDULE_BLOCKED"),
                arguments(named("10:00~12:30 AVAILABLE만"), "SCHEDULE_NOT_COVERED"),
                arguments(named("공연 가능 지역 26"), "REGION"),
                arguments(named("출연료 최소 1200000"), "BUDGET"),
                arguments(named("행사가 정한 공연 형태가 프로필에 없음"), "PERFORMANCE_TYPE"),
                arguments(named("장르 [ROCK]"), "GENRE"));
    }

    private static Case named(String change) {
        return cases().stream()
                .filter(example -> example.change().equals(change))
                .findFirst()
                .orElseThrow();
    }

    private void apply(Case example) {
        profile = example.profile();
        slots = example.slots();
        eventArtistType = example.eventType();
    }

    private EligibilityFilter filter(SimpleMeterRegistry meters) {
        return new EligibilityFilter(
                ids -> Map.of(viewer, new ArtistAccount(UserRole.ARTIST, UserStatus.ACTIVE)),
                ids -> profile == null ? Map.of() : Map.of(viewer, profile),
                RangeScheduleReader.of((ids, from, to) -> slots.isEmpty() ? Map.of() : Map.of(viewer, slots)),
                meters);
    }

    private MusicCandidate candidate() {
        return new MusicCandidate(UUID.randomUUID(), 1L, viewer, RightsBasis.DECLARED, false);
    }

    private boolean judge() {
        return judge(event());
    }

    private boolean judge(Event event) {
        when(identity.isVerifiedArtist(viewer)).thenReturn(verified);
        MatchingArtistCanViewPrivateEvent seat = new MatchingArtistCanViewPrivateEvent(
                identity,
                ids -> profile == null ? Map.of() : Map.of(viewer, profile),
                RangeScheduleReader.of((ids, from, to) -> slots.isEmpty() ? Map.of() : Map.of(viewer, slots)));
        return seat.canView(event, viewer);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void 계약의_예시마다_목록의_일괄_판정이_행_판정과_같다(Case example) {
        apply(example);
        Event event = event();

        assertThat(judgeAll(List.of(event))).isEqualTo(judge(event) ? Set.of(event.getId()) : Set.of());
    }

    @Test
    void 일괄_판정은_실명_본인확인이나_프로필이_없으면_후보를_읽지_않는다() {
        Supplier<List<Event>> candidates = () -> {
            throw new AssertionError("후보를 읽으면 안 된다");
        };
        verified = false;
        assertThat(seat().visibleAmong(viewer, candidates)).isEmpty();

        verified = true;
        profile = null;
        assertThat(seat().visibleAmong(viewer, candidates)).isEmpty();
    }

    @Test
    void 일괄_판정에서_한_행사의_판정이_실패하면_그_행사만_빼고_ERROR를_남긴다() {
        Event healthy = event();
        Event broken = spy(event());
        doThrow(new IllegalStateException("깨진 행사")).when(broken).getGenres();

        try (CapturedLogs logs = CapturedLogs.of(MatchingArtistCanViewPrivateEvent.class)) {
            assertThat(judgeAll(List.of(broken, healthy))).containsExactly(healthy.getId());

            assertThat(logs.linesStartingWith("PRIVATE 행사 목록 판정"))
                    .singleElement()
                    .asString()
                    .startsWith("ERROR PRIVATE 행사 목록 판정에 실패해 그 행사를 뺐다: eventId=%s, viewerId=%s"
                            .formatted(broken.getId(), viewer));
        }
    }

    @Test
    void 일괄_판정은_후보가_1000건을_넘을_때만_WARN을_남긴다() {
        Event event = event();

        try (CapturedLogs logs = CapturedLogs.of(MatchingArtistCanViewPrivateEvent.class)) {
            judgeAll(Collections.nCopies(1000, event));
            assertThat(logs.linesStartingWith("PRIVATE 행사 목록 판정")).isEmpty();

            judgeAll(Collections.nCopies(1001, event));
            assertThat(logs.linesStartingWith("PRIVATE 행사 목록 판정"))
                    .containsExactly("WARN PRIVATE 행사 목록 판정 후보가 많다: candidates=1001");
        }
    }

    private Set<UUID> judgeAll(List<Event> events) {
        return seat().visibleAmong(viewer, () -> events);
    }

    /** 목록의 일괄 판정용. 일정은 지금의 `slots`를 준다. */
    private MatchingArtistCanViewPrivateEvent seat() {
        when(identity.isVerifiedArtist(viewer)).thenReturn(verified);
        return new MatchingArtistCanViewPrivateEvent(
                identity, ids -> profile == null ? Map.of() : Map.of(viewer, profile), new ArtistScheduleReader() {
                    @Override
                    public Map<UUID, List<ScheduleSlot>> findByArtistIds(
                            Collection<UUID> artistIds, LocalDateTime from, LocalDateTime to) {
                        throw new UnsupportedOperationException("일괄 판정은 행사 구간 목록으로 읽는다");
                    }

                    @Override
                    public List<ScheduleSlot> findTouchingAny(UUID artistId, List<Event> events) {
                        return slots;
                    }
                });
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

    private static ArtistProfile profile(Set<String> regions, Long feeMin, Set<ArtistType> types, Set<Genre> genres) {
        return new ArtistProfile(regions, feeMin, types, genres);
    }

    private static ScheduleSlot slot(int fromHour, int fromMinute, int toHour, int toMinute, ScheduleStatus status) {
        return new ScheduleSlot(
                LocalDateTime.of(2026, 11, 7, fromHour, fromMinute),
                LocalDateTime.of(2026, 11, 7, toHour, toMinute),
                status);
    }
}
