package com.nsu.capstone.recommendation.eligibility.application;

import com.nsu.capstone.event.recommendation.EligibilityInput;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.recommendation.eligibility.application.ArtistConditions.Rejection;
import com.nsu.capstone.recommendation.eligibility.domain.ArtistProfile;
import com.nsu.capstone.recommendation.eligibility.domain.EligibilityCondition;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import com.nsu.capstone.recommendation.eligibility.domain.ScheduleSlot;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 후보 곡을 필수 조건(SSOT AI-MATCH-051)으로 거른다. 판정식은 ADR recommendation_eligibility/00이다.
 * 창구마다 조회는 한 번이라서, 아티스트 수와 관계없이 조회 횟수가 일정하다.
 *
 * <p>호출하는 쪽이 지킬 전제는 다음과 같다(ADR Consequences).
 * <ul>
 *   <li>{@link MusicCandidate}의 권리 정보는 서버가 곡 테이블에서 읽은 값이다. 클라이언트 입력을 넣지 않는다.
 *   <li>AI 호출과 같은 DB 트랜잭션 안에서 부르지 않는다.
 *   <li>{@link EligibilityInput}은 행사 검증을 거친 값이다. {@code start < end}이고 regionCode는
 *       5자리라고 보고 다시 검사하지 않는다.
 * </ul>
 */
@Service
@Slf4j
public class EligibilityFilter {

    private static final String PASSED_METER = "eligibility.passed";
    private static final String REJECTED_METER = "eligibility.rejected";

    private final ArtistAccountReader accountReader;
    private final ArtistProfileReader profileReader;
    private final ArtistScheduleReader scheduleReader;
    private final MeterRegistry meterRegistry;

    public EligibilityFilter(
            ArtistAccountReader accountReader,
            ArtistProfileReader profileReader,
            ArtistScheduleReader scheduleReader,
            MeterRegistry meterRegistry) {
        this.accountReader = accountReader;
        this.profileReader = profileReader;
        this.scheduleReader = scheduleReader;
        this.meterRegistry = meterRegistry;
        // 0과 지표 없음을 구분하려고 모든 카운터를 미리 0으로 등록한다.
        meterRegistry.counter(PASSED_METER);
        for (Rejection rejection : Rejection.values()) {
            meterRegistry.counter(REJECTED_METER, "condition", rejection.name());
        }
    }

    public List<EligibleMusic> filter(EligibilityInput event, List<MusicCandidate> candidates) {
        Map<Rejection, Long> rejected = new EnumMap<>(Rejection.class);
        List<EligibleMusic> eligible = decide(event, candidates, rejected);
        rejected.forEach((rejection, count) -> meterRegistry
                .counter(REJECTED_METER, "condition", rejection.name())
                .increment(count));
        meterRegistry.counter(PASSED_METER).increment(eligible.size());
        // 식별자와 개인정보는 남기지 않는다. 조건별 탈락 분포를 보는 데 쓴다.
        // 창구가 빈 결과를 돌려주는 고장은 분포가 한꺼번에 바뀌는 것으로만 드러난다.
        log.info("Eligibility 판정을 마쳤다: 후보 {}곡, 통과 {}곡, 조건별 탈락 {}", candidates.size(), eligible.size(), rejected);
        return eligible;
    }

    private List<EligibleMusic> decide(
            EligibilityInput event, List<MusicCandidate> candidates, Map<Rejection, Long> rejected) {
        List<MusicCandidate> accountAndCopyrightPassed = filterAccountAndCopyright(candidates);
        long copyrightPassedCount = candidates.stream()
                .filter(EligibilityFilter::isCopyrightSatisfied)
                .count();
        addRejected(rejected, Rejection.COPYRIGHT, candidates.size() - copyrightPassedCount);
        addRejected(rejected, Rejection.ACCOUNT, copyrightPassedCount - accountAndCopyrightPassed.size());
        if (accountAndCopyrightPassed.isEmpty()) {
            return List.of();
        }
        Set<UUID> artistIds = artistIdsOf(accountAndCopyrightPassed);
        Map<UUID, ArtistProfile> profiles = profileReader.findByArtistIds(artistIds);
        Map<UUID, List<ScheduleSlot>> schedules = scheduleReader.findByArtistIds(artistIds, event.start(), event.end());
        List<EligibleMusic> eligible = new ArrayList<>();
        for (MusicCandidate music : accountAndCopyrightPassed) {
            Rejection failed = ArtistConditions.firstFailure(
                    event, profiles.get(music.artistId()), schedules.getOrDefault(music.artistId(), List.of()));
            if (failed == null) {
                eligible.add(new EligibleMusic(
                        music.musicId(), music.audioRevision(), music.artistId(), passedConditions(event)));
            } else {
                rejected.merge(failed, 1L, Long::sum);
            }
        }
        return List.copyOf(eligible);
    }

    private static void addRejected(Map<Rejection, Long> rejected, Rejection rejection, long count) {
        if (count > 0) {
            rejected.put(rejection, count);
        }
    }

    /**
     * 검색창 즉시 추천(API 02 §8.3)처럼 행사 없이 계정 조건과 저작권 조건만 평가한다. 아티스트 프로필이 없는 곡은 응답에
     * 담을 수 없어, AI에 보내면 순위 자리만 차지하므로 여기서 뺀다. 행사 경로의 탈락 지표에는 섞지 않는다.
     */
    public List<EligibleMusic> filterWithoutEvent(List<MusicCandidate> candidates) {
        List<EligibleMusic> eligible = withProfile(filterAccountAndCopyright(candidates)).stream()
                .map(music -> new EligibleMusic(
                        music.musicId(),
                        music.audioRevision(),
                        music.artistId(),
                        List.of(EligibilityCondition.ACCOUNT_ACTIVE, EligibilityCondition.COPYRIGHT_SATISFIED)))
                .toList();
        log.info("행사 없는 Eligibility 판정을 마쳤다: 후보 {}곡, 통과 {}곡", candidates.size(), eligible.size());
        return eligible;
    }

    private List<MusicCandidate> withProfile(List<MusicCandidate> candidates) {
        if (candidates.isEmpty()) {
            return candidates;
        }
        Set<UUID> artistIds =
                profileReader.findByArtistIds(artistIdsOf(candidates)).keySet();
        return candidates.stream()
                .filter(music -> artistIds.contains(music.artistId()))
                .toList();
    }

    /**
     * 다시 보기(API 02 §4.2)처럼 행사 조건 없이 계정 조건과 저작권 조건만 판정한다. 음원 처리 상태,
     * AI_RECOMMENDATION_ENABLED, 곡 삭제는 여기서 보지 않는다.
     */
    public List<MusicCandidate> filterAccountAndCopyright(List<MusicCandidate> candidates) {
        List<MusicCandidate> copyrightPassed = candidates.stream()
                .filter(EligibilityFilter::isCopyrightSatisfied)
                .toList();
        if (copyrightPassed.isEmpty()) {
            return List.of();
        }
        Set<UUID> activeArtistIds = accountReader.findByArtistIds(artistIdsOf(copyrightPassed)).entrySet().stream()
                .filter(entry -> entry.getValue().role() == UserRole.ARTIST
                        && entry.getValue().status() == UserStatus.ACTIVE)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        return copyrightPassed.stream()
                .filter(music -> activeArtistIds.contains(music.artistId()))
                .toList();
    }

    private static Set<UUID> artistIdsOf(List<MusicCandidate> candidates) {
        return candidates.stream().map(MusicCandidate::artistId).collect(Collectors.toSet());
    }

    private static boolean isCopyrightSatisfied(MusicCandidate music) {
        return hasAcceptedRightsBasis(music) && !music.isSuspended();
    }

    /**
     * switch에 default를 두지 않아, RightsBasis에 값이 늘면 컴파일 오류로 통과 여부를 정하게 한다.
     */
    private static boolean hasAcceptedRightsBasis(MusicCandidate music) {
        if (music.rightsBasis() == null) {
            return false;
        }
        return switch (music.rightsBasis()) {
            case DECLARED, VERIFIED -> true;
            // 권리를 확인하지 않은 시연 시드 곡은 행사에 추천하지 않는다(ADR music_upload/04 §9).
            case DEMO_SEED -> false;
        };
    }

    private static List<EligibilityCondition> passedConditions(EligibilityInput event) {
        List<EligibilityCondition> passed = new ArrayList<>(List.of(
                EligibilityCondition.ACCOUNT_ACTIVE,
                EligibilityCondition.COPYRIGHT_SATISFIED,
                EligibilityCondition.SCHEDULE_AVAILABLE,
                EligibilityCondition.REGION_REACHABLE,
                EligibilityCondition.BUDGET_WITHIN_RANGE));
        if (event.artistType() != null) {
            passed.add(EligibilityCondition.PERFORMANCE_TYPE_MATCHED);
        }
        return List.copyOf(passed);
    }
}
