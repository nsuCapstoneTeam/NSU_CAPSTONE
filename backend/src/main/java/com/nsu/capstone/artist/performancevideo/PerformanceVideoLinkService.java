package com.nsu.capstone.artist.performancevideo;

import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class PerformanceVideoLinkService {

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

    void delete(UUID artistId, UUID performanceVideoLinkId) {
        throw new UnsupportedOperationException();
    }
}
