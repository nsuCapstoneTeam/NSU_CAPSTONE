package com.nsu.capstone.comment.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link CommentWriters}를 계정 상태 확인({@link AccountWriteAccess})과 프로필 유무로 잇는 어댑터. */
@Component
@RequiredArgsConstructor
class AccountCommentWriters implements CommentWriters {

    private final AccountWriteAccess accounts;
    private final EventPartnerProfiles partnerProfiles;

    @Override
    public Writer require(UUID userId) {
        UserRole role = accounts.requireActive(userId);
        // shortcut: #245·#254 머지 전 임시 분기, 어댑터 연결 때 제거
        if (role == UserRole.ARTIST) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
        }
        if (role == UserRole.EVENT_PARTNER
                && !partnerProfiles.displayNames(List.of(userId)).containsKey(userId)) {
            throw new BusinessException(ErrorCode.PROFILE_REQUIRED);
        }
        return new Writer(userId, role);
    }
}
