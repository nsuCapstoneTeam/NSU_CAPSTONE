package com.nsu.capstone.artist.performancevideo;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class PerformanceVideoLinkService {

    private static final Pattern CANONICAL_UUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final PerformanceVideoLinkRepository repository;
    private final ArtistReadAccess readAccess;
    private final UuidV7Generator uuidV7Generator;
    private final Clock clock;

    /** 본인 ARTIST와 EVENT_PARTNER의 열람(17 §4.1). 접근 규칙은 09 §4.2와 같다. */
    List<PerformanceVideoLink> list(UUID callerId, UserRole callerRole, UUID artistId) {
        readAccess.require(callerId, callerRole, artistId);
        return repository.findByArtist(artistId);
    }

    @Transactional
    PerformanceVideoLink add(UUID artistId, PerformanceVideoLinkRequest request) {
        PerformanceVideoLinkDraft draft = request.toDraft();
        ParsedVideo video = draft.video();
        PerformanceVideoLink link = new PerformanceVideoLink(
                uuidV7Generator.generate(), video.platform(), video.videoId(), video.vimeoHash(), draft.title());
        repository.insert(artistId, link, Instant.now(clock));
        return link;
    }

    /** 다른 아티스트의 링크와 없는 링크는 지우지 않고 같은 204다(17 §4.4). */
    void delete(UUID artistId, UUID performanceVideoLinkId) {
        repository.delete(artistId, performanceVideoLinkId);
    }

    /** 경로의 {@code performanceVideoLinkId}는 정규형 UUID(대소문자 구분 없음)만 받는다(17 §4.3). */
    static UUID parseLinkId(String raw) {
        if (!CANONICAL_UUID.matcher(raw).matches()) {
            throw new BusinessException(ErrorCode.INVALID_PERFORMANCE_VIDEO_LINK_ID);
        }
        return UUID.fromString(raw);
    }
}
