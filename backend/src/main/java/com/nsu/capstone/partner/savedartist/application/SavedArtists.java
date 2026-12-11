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

    /** 보이는 저장의 상한(계약 18 §3 4번) */
    static final int LIMIT = 100;

    private final SavedArtistTable table;
    private final AccountWriteAccess accountWriteAccess;
    private final Clock clock;

    @Transactional
    public void save(UUID eventPartnerId, UUID artistId) {
        accountWriteAccess.requireActive(eventPartnerId);
        if (!table.lockActiveArtist(artistId)) {
            throw new BusinessException(ErrorCode.ARTIST_NOT_FOUND);
        }
        table.lockEventPartner(eventPartnerId);
        if (table.exists(eventPartnerId, artistId)) {
            return;
        }
        if (table.countVisible(eventPartnerId) >= LIMIT) {
            throw new BusinessException(ErrorCode.SAVED_ARTIST_LIMIT_EXCEEDED);
        }
        table.insert(eventPartnerId, artistId, clock.instant());
    }
}
