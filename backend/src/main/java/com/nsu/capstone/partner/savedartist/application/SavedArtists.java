package com.nsu.capstone.partner.savedartist.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.partner.savedartist.repository.SavedArtistTable;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관심 아티스트 저장·해제(계약 18 §3, §4, §6.2). */
@Service
@RequiredArgsConstructor
public class SavedArtists {

    private final SavedArtistTable table;
    private final AccountWriteAccess accountWriteAccess;
    private final Clock clock;

    @Transactional
    public void save(UUID eventPartnerId, UUID artistId) {
        accountWriteAccess.requireActive(eventPartnerId);
        if (!table.lockActiveArtist(artistId)) {
            throw new BusinessException(ErrorCode.ARTIST_NOT_FOUND);
        }
        table.insert(eventPartnerId, artistId, clock.instant());
    }
}
