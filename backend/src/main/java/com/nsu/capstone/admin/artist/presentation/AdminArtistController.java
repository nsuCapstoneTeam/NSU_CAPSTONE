package com.nsu.capstone.admin.artist.presentation;

import com.nsu.capstone.admin.artist.application.AdminArtistQueryService;
import com.nsu.capstone.admin.artist.application.HistoryPage;
import com.nsu.capstone.admin.artist.application.HistoryWindow;
import com.nsu.capstone.admin.artist.presentation.dto.AdminArtistResponse;
import com.nsu.capstone.admin.artist.presentation.dto.EvidenceEventResponse;
import com.nsu.capstone.admin.artist.presentation.dto.ExternalAccountEventResponse;
import com.nsu.capstone.admin.auth.AdminApi;
import com.nsu.capstone.event.presentation.dto.PageResponse;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** 관리자 아티스트 조회(계약 12). */
@AdminApi
@RequestMapping("/api/admin/v1/artists/{artistId}")
@RequiredArgsConstructor
public class AdminArtistController {

    private final AdminArtistQueryService queryService;

    // artistId를 문자열로 받는다. 변환을 MVC에 맡기면 계약의 검사 순서(INVALID_ARTIST_ID 먼저)를 정할 수 없다
    @GetMapping
    public AdminArtistResponse summary(@PathVariable String artistId) {
        return AdminArtistResponse.from(queryService.view(ArtistReadAccess.parseArtistId(artistId)));
    }

    @GetMapping("/evidence-events")
    public PageResponse<EvidenceEventResponse> evidenceEvents(
            @PathVariable String artistId,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String size) {
        UUID target = ArtistReadAccess.parseArtistId(artistId);
        return page(queryService.evidenceHistory(target, HistoryWindow.of(page, size)), EvidenceEventResponse::from);
    }

    @GetMapping("/external-account-events")
    public PageResponse<ExternalAccountEventResponse> externalAccountEvents(
            @PathVariable String artistId,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String size) {
        UUID target = ArtistReadAccess.parseArtistId(artistId);
        return page(
                queryService.externalAccountHistory(target, HistoryWindow.of(page, size)),
                ExternalAccountEventResponse::from);
    }

    private static <S, T> PageResponse<T> page(HistoryPage<S> history, Function<S, T> mapper) {
        return new PageResponse<>(
                history.items().stream().map(mapper).toList(),
                history.page(),
                history.size(),
                history.totalElements(),
                Math.toIntExact(Math.ceilDiv(history.totalElements(), history.size())));
    }
}
