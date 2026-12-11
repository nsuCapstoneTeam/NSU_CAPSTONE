package com.nsu.capstone.partner.savedartist.application;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.partner.savedartist.repository.SavedArtistRow;
import com.nsu.capstone.partner.savedartist.repository.SavedArtistTable;
import com.nsu.capstone.trust.profile.application.TrustProfileQueryService;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 목록·개수·프로필·Trust Profile을 한 DB 스냅숏에서 읽는다(계약 18 §2.2). 이미지 서명은 이 트랜잭션 밖에서 한다. */
@Component
@RequiredArgsConstructor
class SavedArtistSnapshotReader {

    private final SavedArtistTable table;
    private final ArtistProfiles artistProfiles;
    private final TrustProfileQueryService trustProfiles;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Snapshot read(UUID eventPartnerId, long offset, int limit) {
        List<SavedArtistRow> rows = table.findVisiblePage(eventPartnerId, offset, limit);
        long total = table.countVisible(eventPartnerId);
        List<UUID> artistIds = rows.stream().map(SavedArtistRow::artistId).toList();
        return new Snapshot(
                rows, total, artistProfiles.findByArtistIds(artistIds), trustProfiles.findByArtistIds(artistIds));
    }

    /** 프로필이 없는 아티스트는 {@code profiles}에 키가 없다. */
    record Snapshot(
            List<SavedArtistRow> rows,
            long total,
            Map<UUID, SavedArtistProfile> profiles,
            Map<UUID, TrustProfile> trustProfiles) {}
}
