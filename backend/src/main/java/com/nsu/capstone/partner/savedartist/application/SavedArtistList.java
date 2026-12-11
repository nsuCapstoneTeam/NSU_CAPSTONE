package com.nsu.capstone.partner.savedartist.application;

import com.nsu.capstone.partner.savedartist.repository.SavedArtistRow;
import com.nsu.capstone.profileimage.ProfileImageUrl;
import com.nsu.capstone.profileimage.ProfileImages;
import java.util.Map;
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
    private final ProfileImages profileImages;

    public Page<SavedArtistView> list(UUID eventPartnerId, int page, int size) {
        PageRequest request = PageRequest.of(page, size);
        SavedArtistSnapshotReader.Snapshot snapshot = reader.read(eventPartnerId, request.getOffset(), size);
        Map<UUID, ProfileImageUrl> images = profileImages.ofArtists(
                snapshot.rows().stream().map(SavedArtistRow::artistId).toList());
        return new PageImpl<>(
                snapshot.rows().stream()
                        .map(row -> new SavedArtistView(
                                row.artistId(),
                                row.savedAt(),
                                snapshot.profiles().get(row.artistId()),
                                images.get(row.artistId()),
                                snapshot.trustProfiles().get(row.artistId())))
                        .toList(),
                request,
                snapshot.total());
    }
}
