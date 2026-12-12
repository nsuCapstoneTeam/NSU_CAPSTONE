package com.nsu.capstone.artist.performancevideo;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
class PerformanceVideoLinkService {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    private static final String DEADLOCK_DETECTED = "40P01";
    private static final String DUPLICATE_CONSTRAINT = "uq_performance_video_links_video";
    private static final String LIMIT_CONSTRAINT = "ck_performance_video_links_limit";

    private final PerformanceVideoLinkRepository repository;
    private final ArtistReadAccess readAccess;
    private final ArtistWriteAccess writeAccess;
    private final UuidV7Generator uuidV7Generator;
    private final Clock clock;

    /** 본인 ARTIST와 EVENT_PARTNER의 열람(17 §4.1). 접근 규칙은 09 §4.2와 같다. */
    List<PerformanceVideoLink> list(UUID callerId, UserRole callerRole, UUID artistId) {
        readAccess.require(callerId, callerRole, artistId);
        return repository.findByArtist(artistId);
    }

    /**
     * 추가(17 §5.1). 같은 아티스트의 추가를 잠금으로 세운 뒤 중복을 먼저 보고, 상한은 삽입 가드 트리거가 센다. 중복이 상한보다 먼저인 것은
     * 응답을 받지 못해 다시 보낸 10번째 추가가 "이미 등록함"을 받게 하기 위해서다(17 §4.4).
     * 격리 수준은 DB 기본값에 맡기지 않고 {@code READ COMMITTED}로 지정한다. 삽입 가드 트리거가 그 밖의 추가를 거절한다(17 §5.1).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    PerformanceVideoLink add(UUID artistId, PerformanceVideoLinkRequest request) {
        repository.limitLockWait();
        try {
            writeAccess.require(artistId);
            PerformanceVideoLinkDraft draft = request.toDraft();
            ParsedVideo video = draft.video();
            repository.lockArtist(artistId);
            if (repository.exists(artistId, video)) {
                throw new BusinessException(ErrorCode.PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS);
            }
            PerformanceVideoLink link = new PerformanceVideoLink(
                    uuidV7Generator.generate(), video.platform(), video.videoId(), video.vimeoHash(), draft.title());
            repository.insert(artistId, link, Instant.now(clock));
            return link;
        } catch (DataAccessException exception) {
            throw translate(exception, artistId);
        }
    }

    /**
     * DB가 거절한 이유를 응답 코드로 옮긴다(17 §5.2). 제약 이름까지 맞을 때만 409이고, 잠금 대기 초과(55P03)와 교착(40P01)은 503이다.
     * 나머지는 그대로 올려 500이다. 전역 핸들러는 BusinessException을 기록하지 않으므로 503은 여기서 남긴다. 제목과 주소는 남기지 않는다.
     */
    private static RuntimeException translate(DataAccessException exception, UUID artistId) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (!(cause instanceof PSQLException postgres)) {
                continue;
            }
            String state = postgres.getSQLState();
            String constraint = postgres.getServerErrorMessage() == null
                    ? null
                    : postgres.getServerErrorMessage().getConstraint();
            if (UNIQUE_VIOLATION.equals(state) && DUPLICATE_CONSTRAINT.equals(constraint)) {
                return new BusinessException(ErrorCode.PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS);
            }
            if (CHECK_VIOLATION.equals(state) && LIMIT_CONSTRAINT.equals(constraint)) {
                return new BusinessException(ErrorCode.PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED);
            }
            if (LOCK_NOT_AVAILABLE.equals(state) || DEADLOCK_DETECTED.equals(state)) {
                log.warn("공연 영상 링크 잠금을 잡지 못했다: 아티스트 {}, SQLState {}", artistId, state);
                return new BusinessException(ErrorCode.PERFORMANCE_VIDEO_LINK_BUSY);
            }
        }
        return exception;
    }

    /**
     * 다른 아티스트의 링크와 없는 링크는 지우지 않고 같은 204다(17 §4.4). 겹친 삭제가 40001이 아니라 204가 되도록 {@code READ COMMITTED}로
     * 지정한다(17 §5.1).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    void delete(UUID artistId, UUID performanceVideoLinkId) {
        repository.limitLockWait();
        try {
            repository.delete(artistId, performanceVideoLinkId);
        } catch (DataAccessException exception) {
            throw translate(exception, artistId);
        }
    }

    /** 경로의 {@code performanceVideoLinkId}는 정규형 UUID(대소문자 구분 없음)만 받는다(17 §4.3). */
    static UUID parseLinkId(String raw) {
        if (!CANONICAL_UUID.matcher(raw).matches()) {
            throw new BusinessException(ErrorCode.INVALID_PERFORMANCE_VIDEO_LINK_ID);
        }
        return UUID.fromString(raw);
    }
}
