package com.nsu.capstone.comment.application;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link CommentWriters}를 계정 상태 확인({@link AccountWriteAccess})과 프로필 유무로 잇는 어댑터. */
@Component
@RequiredArgsConstructor
class AccountCommentWriters implements CommentWriters {

    private final AccountWriteAccess accounts;
    private final IdentityVerifications identities;
    private final ArtistProfiles artistProfiles;
    private final EventPartnerProfiles partnerProfiles;

    @Override
    public Writer require(UUID userId) {
        UserRole role = accounts.requireActive(userId);
        if (role == UserRole.ARTIST && !identities.isVerifiedArtist(userId)) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
        }
        if (!hasProfile(userId, role)) {
            throw new BusinessException(ErrorCode.PROFILE_REQUIRED);
        }
        return new Writer(userId, role);
    }

    private boolean hasProfile(UUID userId, UserRole role) {
        return switch (role) {
            case ARTIST -> artistProfiles.findByArtistIds(List.of(userId)).containsKey(userId);
            case EVENT_PARTNER -> partnerProfiles.displayNames(List.of(userId)).containsKey(userId);
        };
    }
}
