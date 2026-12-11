package com.nsu.capstone.partner.savedartist.application;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** 관심 아티스트 목록. 트랜잭션을 열지 않는다(이미지 서명이 트랜잭션 밖이어야 한다, 계약 18 §2.2). */
@Service
@RequiredArgsConstructor
public class SavedArtistList {

    private final SavedArtistSnapshotReader reader;

    public Page<SavedArtistView> list(UUID eventPartnerId, int page, int size) {
        PageRequest request = PageRequest.of(page, size);
        SavedArtistSnapshotReader.Snapshot snapshot = reader.read(eventPartnerId, request.getOffset(), size);
        return new PageImpl<>(
                snapshot.rows().stream()
                        .map(row -> new SavedArtistView(row.artistId(), row.savedAt()))
                        .toList(),
                request,
                snapshot.total());
    }
}
