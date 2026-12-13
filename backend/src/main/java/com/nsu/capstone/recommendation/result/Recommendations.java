package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.artist.airecommendation.AiConsentLocks;
import com.nsu.capstone.event.domain.Keyphrase;
import com.nsu.capstone.event.domain.MusicConditions;
import com.nsu.capstone.event.recommendation.EventRecommendationInputService;
import com.nsu.capstone.event.recommendation.EventSnapshot;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.music.AudioUrls;
import com.nsu.capstone.music.SignedAudioUrl;
import com.nsu.capstone.recommendation.eligibility.application.EligibilityFilter;
import com.nsu.capstone.recommendation.eligibility.domain.EligibleMusic;
import com.nsu.capstone.recommendation.eligibility.domain.MusicCandidate;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 추천 결과 모듈의 유일한 진입점. 트랜잭션 경계가 이 파일에 보인다. */
@Slf4j
@Service
@RequiredArgsConstructor
class Recommendations {

    /** PostgreSQL SQL state {@code lock_not_available}: {@code lock_timeout}을 넘겨 끊긴 대기 */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    /** PostgreSQL SQL state {@code deadlock_detected} */
    private static final String DEADLOCK_DETECTED = "40P01";

    /** 기록할 때 주소에 이만큼은 남아 있어야 한다(ADR recommendation_generation/03 D8). */
    private static final Duration MINIMUM_REMAINING = Duration.ofSeconds(30);

    private final EventRecommendationInputService eventInputs;
    private final GenerationLocks locks;
    private final GenerationQuota quota;
    private final MusicCatalog catalog;
    private final EligibilityFilter eligibility;
    private final MappingGate mappingGate;
    private final AiMusicSearch aiSearch;
    private final ResultTable results;
    private final RecommendationViews views;
    private final InstantSearchGuard instantSearches;
    private final AudioUrls audioUrls;
    private final AudioUrlIssuanceTable issuances;
    private final PlaybackTokens playbackTokens;
    private final AccountWriteAccess accounts;
    private final AiConsentLocks consentLocks;
    private final UuidV7Generator ids;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    /** 추천을 만들어 저장하고 응답 시점의 값으로 돌려준다(02 §1). 그동안의 로그에는 eventId가 붙는다. */
    RecommendationView generate(UUID eventId, UUID callerId) {
        try (MDC.MDCCloseable tagged = MDC.putCloseable("eventId", eventId.toString())) {
            return createAndShow(eventId, callerId);
        }
    }

    /** 이 서버가 곡 재생 주소를 발급하는지(02 §2.0). 응답 시점의 서버 상태다. */
    boolean isPlaybackEnabled() {
        return audioUrls.isEnabled();
    }

    /** 재생 스위치가 꺼져 있으면 503 PLAYBACK_UNAVAILABLE. 경로나 행사를 보기 전에 부른다. */
    void requirePlayback() {
        if (!audioUrls.isEnabled()) {
            throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
        }
    }

    /** 행사 추천 곡의 재생 주소(02 §2.5). 판정(tx1) → 서명(트랜잭션 밖) → 기록(tx2)(ADR recommendation_generation/03 D8). */
    IssuedAudioUrl audioUrl(UUID eventId, UUID recommendationId, UUID musicId, UUID callerId) {
        PlayableAudio playable = RecommendationViews.readOnlySnapshot(transactions)
                .execute(status -> {
                    eventInputs.requireRecommendationResultAccess(eventId, callerId);
                    requireResultOfEvent(recommendationId, eventId);
                    requireLatestResult(recommendationId, eventId);
                    return requirePlayable(recommendationId, musicId);
                });
        Issuance issuance = new Issuance(
                "추천 결과 " + recommendationId,
                () -> requireLatestResult(recommendationId, eventId),
                (issued, url) -> issuances.insertEventRecommendation(callerId, recommendationId, issued, url));
        return issue(callerId, playable, issuance);
    }

    /**
     * 즉시 추천 곡의 재생 주소(02 §8.6). 재생 표가 이 회원에게 이 곡을 보여 줬다는 증거다. 판정(tx1) → 서명(트랜잭션 밖) → 기록(tx2)은
     * 행사 추천과 같고, 결과 행이 없어 최신 결과 확인만 없다(ADR recommendation_generation/04 D4).
     */
    IssuedAudioUrl instantAudioUrl(UUID musicId, String playbackToken, UUID callerId) {
        MusicRevision shown = playbackTokens.verify(playbackToken, callerId, musicId);
        PlayableAudio playable = RecommendationViews.readOnlySnapshot(transactions)
                .execute(status -> views.playable(shown)
                        .orElseThrow(() -> new BusinessException(ErrorCode.MUSIC_NOT_FOUND)));
        Issuance issuance = new Issuance(
                "즉시 추천",
                () -> {},
                (issued, url) -> issuances.insertInstantRecommendation(callerId, issued, url));
        return issue(callerId, playable, issuance);
    }

    /** 서명하고 기록한다. 서명하는 동안 음원이 바뀌었으면 새 음원으로 한 번만 다시 한다. 만료된 주소는 주지 않는다. */
    private IssuedAudioUrl issue(UUID callerId, PlayableAudio playable, Issuance issuance) {
        UUID musicId = playable.current().musicId();
        SignedAudioUrl url = audioUrls.sign(musicId, playable.current().audioRevision());
        PlayableAudio judged = record(callerId, issuance, playable, url);
        if (!judged.current().equals(playable.current())) {
            url = audioUrls.sign(musicId, judged.current().audioRevision());
            PlayableAudio again = record(callerId, issuance, judged, url);
            if (!again.current().equals(judged.current())) {
                log.warn("다시 서명한 뒤에도 음원이 바뀌어 주소를 주지 않는다: {}, 곡 {}", issuance.label(), musicId);
                throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
            }
        }
        // 만료된 주소를 200으로 주지 않는 장치는 이 검사다. 커밋한 기록은 남는다
        if (!clock.instant().isBefore(url.expiresAt())) {
            log.warn("기록한 재생 주소가 응답 전에 만료돼 주지 않는다: {}, 곡 {}", issuance.label(), musicId);
            throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
        }
        return new IssuedAudioUrl(url, judged.availability());
    }

    /** 재생 주소를 기록하는 두 경로의 다른 점. label은 로그용이고 recheck는 tx2에서 다시 확인할 것이다. */
    private record Issuance(String label, Runnable recheck, Insert insert) {}

    @FunctionalInterface
    private interface Insert {
        void into(MusicRevision issued, SignedAudioUrl url);
    }

    /**
     * tx2. 서명한 뒤에 달라진 것을 다시 확인하고 기록한다. 기록이 커밋되지 않으면 주소를 주지 않는다. 돌려주는 값은 이 트랜잭션의 곡 판정이고, 그
     * revision이 서명한 것과 다르면 기록하지 않은 것이다.
     */
    private PlayableAudio record(UUID callerId, Issuance issuance, PlayableAudio signed, SignedAudioUrl url) {
        TransactionTemplate issue = new TransactionTemplate(transactions);
        // 잠금을 기다린 뒤의 판정이 앞 트랜잭션의 커밋을 보게 한다. DB 기본값에 맡기지 않는다.
        issue.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        try {
            return issue.execute(status -> {
                results.limitLockWait();
                accounts.requireActive(callerId);
                // 끄기(동의 철회)·탈퇴와 순서를 정한 뒤에 다시 판정한다
                consentLocks.lockForRead(signed.artistId());
                // 서명하는 동안 저장된 새 결과를 tx1은 보지 못한다
                issuance.recheck().run();
                // 서명한 뒤에 곡을 보여 줄 수 없게 됐으면 주소를 주지 않는다
                PlayableAudio now = views.playable(signed.stored())
                        .orElseThrow(() -> new BusinessException(ErrorCode.MUSIC_NOT_FOUND));
                if (!now.current().equals(signed.current())) {
                    status.setRollbackOnly();
                    return now;
                }
                // 연결 대기와 조회에 시간을 써 곧 끝날 주소는 기록하지 않는다
                if (Duration.between(clock.instant(), url.expiresAt()).compareTo(MINIMUM_REMAINING) < 0) {
                    log.warn(
                            "재생 주소의 남은 시간이 부족해 주소를 주지 않는다: {}, 곡 {}",
                            issuance.label(),
                            signed.current().musicId());
                    throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
                }
                issuance.insert().into(signed.current(), url);
                return now;
            });
        } catch (DataAccessException failure) {
            String sqlState =
                    findSqlState(failure, LOCK_NOT_AVAILABLE, DEADLOCK_DETECTED).orElseThrow(() -> failure);
            log.warn(
                    "재생 기록에 필요한 잠금을 잡지 못해 주소를 주지 않는다: {}, 곡 {}, sqlState={}",
                    issuance.label(),
                    signed.current().musicId(),
                    sqlState);
            throw new BusinessException(ErrorCode.PLAYBACK_UNAVAILABLE);
        }
    }

    private void requireResultOfEvent(UUID recommendationId, UUID eventId) {
        if (!results.exists(recommendationId, eventId)) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_NOT_FOUND);
        }
    }

    private void requireLatestResult(UUID recommendationId, UUID eventId) {
        if (!results.latestId(eventId).equals(Optional.of(recommendationId))) {
            throw new BusinessException(ErrorCode.RECOMMENDATION_OUTDATED);
        }
    }

    private PlayableAudio requirePlayable(UUID recommendationId, UUID musicId) {
        return results.findItem(recommendationId, musicId)
                .flatMap(views::playable)
                .orElseThrow(() -> new BusinessException(ErrorCode.MUSIC_NOT_FOUND));
    }

    /**
     * 검색창 즉시 추천(02 §8). 행사 조건을 평가하지 않고 결과를 저장하지 않는다. 재생 스위치가 켜져 있으면 곡마다 재생 표를 붙인다(ADR
     * recommendation_generation/04 D2·D9).
     */
    InstantResult search(MusicConditions conditions, UUID callerId) {
        try (InstantSearchGuard.Pass pass = instantSearches.enter(callerId)) {
            List<EligibleMusic> eligible = RecommendationViews.readOnlySnapshot(transactions)
                    .execute(status -> eligibility.filterWithoutEvent(catalog.activeCandidates()));
            Ranking ranking = rank(Keyphrase.of(conditions), eligible, eligibility::filterWithoutEvent);
            List<RecommendationView.Item> shown = views.showNow(ranking);
            if (!audioUrls.isEnabled()) {
                return new InstantResult(
                        false,
                        shown.stream()
                                .map(item -> new InstantResult.Item(item, null))
                                .toList());
            }
            // 보여 주는 곡은 AI에 보낸 음원 버전이 지금도 ACTIVE인 곡이다. 표에는 그 보낸 버전을 넣는다
            Map<UUID, MusicRevision> sent = ranking.entries().stream()
                    .collect(Collectors.toMap(entry -> entry.music().musicId(), RankedMusic::revision));
            Instant expiresAt = playbackTokens.expiryFromNow();
            return new InstantResult(
                    true,
                    shown.stream()
                            .map(item -> new InstantResult.Item(
                                    item, playbackTokens.issue(callerId, sent.get(item.musicId()), expiresAt)))
                            .toList());
        }
    }

    private RecommendationView createAndShow(UUID eventId, UUID callerId) {
        EventSnapshot snapshot = eventInputs.snapshotForRecommendation(eventId, callerId);
        StoredResult saved;
        try (GenerationLock lock = locks.acquire(callerId)) {
            quota.check(callerId, eventId);
            List<EligibleMusic> eligible = collectEligible(snapshot);
            Keyphrase keyphrase = Keyphrase.of(snapshot.conditions());
            ResultDraft draft = new ResultDraft(
                    ids.generate(),
                    eventId,
                    callerId,
                    snapshot.conditions(),
                    keyphrase.text(),
                    keyphrase.mappingVersion(),
                    snapshot.fingerprint(),
                    rank(keyphrase, eligible));
            saved = save(draft, lock).orElseThrow(() -> new BusinessException(ErrorCode.EVENT_NOT_FOUND));
        }
        // 저장이 커밋된 뒤라 다음 생성이 이 결과를 센다. 응답을 조립하는 동안은 다음 생성을 막지 않는다.
        return views.assemble(saved, callerId);
    }

    /** 후보와 계정·프로필·일정을 한 스냅숏에서 읽는다. 동시에 참인 적 없는 조건의 조합으로 곡이 통과하지 않는다. AI를 부르기 전에 닫는다. */
    private List<EligibleMusic> collectEligible(EventSnapshot snapshot) {
        return RecommendationViews.readOnlySnapshot(transactions)
                .execute(status -> eligibility.filter(snapshot.eligibility(), catalog.activeCandidates()));
    }

    /** 통과한 곡이 없으면 AI를 부르지 않는다. */
    private Ranking rank(Keyphrase keyphrase, List<EligibleMusic> eligible) {
        return rank(keyphrase, eligible, eligibility::filterAccountAndCopyright);
    }

    private Ranking rank(Keyphrase keyphrase, List<EligibleMusic> eligible, CandidateRule candidateRule) {
        if (eligible.isEmpty()) {
            return Ranking.empty();
        }
        requireDistinctSongs(eligible);
        SearchQuery query = mappingGate
                .admit(keyphrase)
                .orElseThrow(() -> new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE));
        return aiSearch.search(query, eligible, limit -> isStillSendable(eligible, candidateRule, limit));
    }

    /** 후보를 모을 때의 조건 가운데 다시 보내기 전에 새로 확인할 것. 통과한 것만 돌려준다. */
    private interface CandidateRule {
        List<?> passing(List<MusicCandidate> candidates);
    }

    /** 보낸 곡을 새 스냅숏에서 다시 읽는다. 하나라도 달라졌으면 후보를 바꾸지 않고 다시 보내지 않는다(02 §5). */
    private boolean isStillSendable(List<EligibleMusic> sent, CandidateRule candidateRule, Duration limit) {
        TransactionTemplate snapshot = RecommendationViews.readOnlySnapshot(transactions);
        // 호출하는 쪽이 한도에서 포기한 뒤에도 이 트랜잭션이 연결을 오래 잡지 않게 한다. 초 단위로 올림한다.
        snapshot.setTimeout(Math.toIntExact(limit.plusNanos(999_999_999).toSeconds()));
        return snapshot.execute(status -> {
            Map<UUID, MusicFacts> now =
                    catalog.facts(sent.stream().map(EligibleMusic::musicId).toList());
            return sent.stream().allMatch(music -> isRecommendable(music, now.get(music.musicId())))
                    && passesAll(candidateRule, now.values(), sent.size());
        });
    }

    private static boolean isRecommendable(EligibleMusic sent, MusicFacts now) {
        return now != null && now.isActiveAt(sent.audioRevision()) && now.artistRecommendationEnabled();
    }

    private static boolean passesAll(CandidateRule candidateRule, Collection<MusicFacts> music, int expected) {
        return candidateRule
                        .passing(music.stream().map(MusicFacts::asCandidate).toList())
                        .size()
                == expected;
    }

    private static boolean isLockTimeout(DataAccessException failure) {
        return findSqlState(failure, LOCK_NOT_AVAILABLE).isPresent();
    }

    /** 원인 사슬에서 states 가운데 하나인 SQL state를 찾는다. */
    private static Optional<String> findSqlState(DataAccessException failure, String... states) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && Arrays.asList(states).contains(sql.getSQLState())) {
                return Optional.of(sql.getSQLState());
            }
        }
        return Optional.empty();
    }

    /** 곡 읽기의 결함이다. 그대로 보내면 AI 응답 검사가 엉뚱한 원인으로 실패한다. */
    private static void requireDistinctSongs(List<EligibleMusic> eligible) {
        if (eligible.stream().map(EligibleMusic::musicId).distinct().count() != eligible.size()) {
            throw new IllegalStateException("추천 후보에 같은 곡이 두 번 있다");
        }
    }

    /** 저장 시점에 행사가 삭제됐으면 결과를 커밋하고 빈 값이다. 응답만 404가 된다(03 §8.4). */
    private Optional<StoredResult> save(ResultDraft draft, GenerationLock lock) {
        try {
            return saveInTransaction(draft, lock);
        } catch (DataAccessException failure) {
            if (!isLockTimeout(failure)) {
                throw failure;
            }
            log.warn("추천 결과를 저장할 잠금을 3초 안에 잡지 못했다: 행사 {}", draft.eventId());
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }
    }

    private Optional<StoredResult> saveInTransaction(ResultDraft draft, GenerationLock lock) {
        TransactionTemplate save = new TransactionTemplate(transactions);
        // 요청자 잠금을 기다린 뒤의 횟수 재확인이 앞 저장의 커밋을 보게 한다. DB 기본값에 맡기지 않는다.
        save.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        AtomicBoolean callbackReturned = new AtomicBoolean();
        try {
            return save.execute(status -> {
                results.limitLockWait();
                results.lockRequesterAccount(draft.requestedBy());
                quota.recheckInTransaction(draft.requestedBy(), draft.eventId());
                // AI를 기다리는 동안 삭제됐거나 음원이 바뀐 곡은 저장하지 않는다(02 §1.2).
                Ranking ranking = draft.ranking();
                Ranking stillActive = ranking.retainActive(catalog.facts(ranking.musicIds()));
                StoredResult saved = results.insert(draft.withRanking(stillActive), clock.instant());
                boolean eventDeleted = eventInputs
                        .currentFingerprint(draft.eventId(), draft.requestedBy())
                        .isEmpty();
                Optional<StoredResult> outcome = eventDeleted ? Optional.empty() : Optional.of(saved);
                callbackReturned.set(true);
                return outcome;
            });
        } catch (RuntimeException | Error failure) {
            // 콜백이 끝난 뒤의 실패는 커밋 단계의 실패다. 저장됐을 수 있어 만료까지 다음 생성을 막는다(02 §5.1).
            if (callbackReturned.get()) {
                lock.keepUntilExpiry();
                log.warn("추천 결과 저장의 커밋 결과를 알 수 없어 생성 잠금을 만료 시간까지 둔다");
            }
            throw failure;
        }
    }
}
