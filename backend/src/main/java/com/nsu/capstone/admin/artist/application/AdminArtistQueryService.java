package com.nsu.capstone.admin.artist.application;

import com.nsu.capstone.admin.artist.domain.AdminArtistView;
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
        UserAccountRow account =
                users.findAllByIdIn(List.of(artistId)).stream().findFirst().orElseThrow();
        return new AdminArtistView(
                artistId, account.status(), evidence.standing(artistId), externalAccounts.standing(artistId));
    }
}
