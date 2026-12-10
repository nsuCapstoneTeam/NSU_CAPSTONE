package com.nsu.capstone.admin.artist.application;

import com.nsu.capstone.admin.artist.domain.AdminArtistView;
import com.nsu.capstone.admin.artist.domain.EvidenceEvent;
import com.nsu.capstone.admin.artist.domain.ExternalAccountEvent;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.repository.UserAccountRow;
import com.nsu.capstone.identity.repository.UserRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 관리자가 보는 아티스트 정보(계약 12 §2). 한 응답의 값은 한 시점에서 읽는다. */
@Service
@RequiredArgsConstructor
public class AdminArtistQueryService {

    private final UserRepository users;
    private final EvidenceLedgerSource evidence;
    private final ExternalAccountLedgerSource externalAccounts;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminArtistView view(UUID artistId) {
        UserAccountRow account = requireArtist(artistId);
        return new AdminArtistView(
                artistId, account.status(), evidence.standing(artistId), externalAccounts.standing(artistId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HistoryPage<EvidenceEvent> evidenceHistory(UUID artistId, HistoryWindow window) {
        requireArtist(artistId);
        return evidence.history(artistId, window);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HistoryPage<ExternalAccountEvent> externalAccountHistory(UUID artistId, HistoryWindow window) {
        requireArtist(artistId);
        return externalAccounts.history(artistId, window);
    }

    /** 대상은 역할이 ARTIST인 계정이다. 계정 상태는 보지 않는다(계약 12 §2). */
    private UserAccountRow requireArtist(UUID artistId) {
        return users.findAllByIdIn(List.of(artistId)).stream()
                .filter(account -> account.role() == UserRole.ARTIST)
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.ARTIST_NOT_FOUND));
    }
}
