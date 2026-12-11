package com.nsu.capstone.partner.savedartist.application;

import com.nsu.capstone.partner.savedartist.repository.SavedArtistRow;
import com.nsu.capstone.partner.savedartist.repository.SavedArtistTable;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 목록·개수를 한 DB 스냅숏에서 읽는다(계약 18 §2.2). 이미지 서명은 이 트랜잭션 밖에서 한다. */
@Component
@RequiredArgsConstructor
class SavedArtistSnapshotReader {

    private final SavedArtistTable table;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Snapshot read(UUID eventPartnerId, long offset, int limit) {
        List<SavedArtistRow> rows = table.findVisiblePage(eventPartnerId, offset, limit);
        long total = table.countVisible(eventPartnerId);
        return new Snapshot(rows, total);
    }

    record Snapshot(List<SavedArtistRow> rows, long total) {}
}
