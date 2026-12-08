package com.nsu.capstone.community.author;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.repository.UserAccountRow;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글과 게시판이 함께 쓰는 작성자 규칙(10 행사 댓글 API §2·§4.1, 14 게시판 API §2·§4.1). 두 메서드 모두 호출자의
 * 트랜잭션 안에서만 부른다. 트랜잭션 밖에서 부르면 바로 실패한다.
 */
@Service
@RequiredArgsConstructor
public class CommunityAuthors {

    private final AccountWriteAccess accounts;
    private final IdentityVerifications identities;
    private final ArtistProfiles artistProfiles;
    private final EventPartnerProfiles partnerProfiles;
    private final UserRepository users;

    /**
     * 글을 쓸 자격을 확인한다. 호출자의 트랜잭션 안에서 사용자의 {@code users} 행을 잠그고 확인한다. 자격이 없으면 403
     * {@code ACCESS_DENIED}, {@code IDENTITY_VERIFICATION_REQUIRED}, {@code PROFILE_REQUIRED} 순으로 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireWriter(UUID userId) {
        UserRole role = accounts.requireActive(userId);
        if (role == UserRole.ARTIST && !identities.isVerifiedArtist(userId)) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_REQUIRED);
        }
        if (!hasProfile(userId, role)) {
            throw new BusinessException(ErrorCode.PROFILE_REQUIRED);
        }
    }

    /** 작성자 여러 명의 표시 이름을 호출자의 스냅숏으로 한 번에 읽는다. 이름은 글에 복사하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, AuthorDisplay> displayOf(Collection<UUID> authorIds) {
        List<UserAccountRow> rows = users.findAllByIdIn(authorIds);
        // 탈퇴한 작성자는 프로필이 남아 있어도 이름을 보이지 않는다(10 계약 §4.1)
        Map<UUID, String> profileNames = new HashMap<>(partnerProfiles.displayNames(ids(rows, UserRole.EVENT_PARTNER)));
        artistProfiles
                .findByArtistIds(ids(rows, UserRole.ARTIST))
                .forEach((id, profile) -> profileNames.put(id, profile.name()));
        Map<UUID, AuthorDisplay> displays = new HashMap<>();
        rows.forEach(row -> displays.put(row.id(), new AuthorDisplay(row.role(), profileNames.get(row.id()))));
        return displays;
    }

    private boolean hasProfile(UUID userId, UserRole role) {
        return switch (role) {
            case ARTIST -> artistProfiles.findByArtistIds(List.of(userId)).containsKey(userId);
            case EVENT_PARTNER -> partnerProfiles.displayNames(List.of(userId)).containsKey(userId);
        };
    }

    private static List<UUID> ids(List<UserAccountRow> rows, UserRole role) {
        return rows.stream()
                .filter(row -> row.role() == role && row.status() != UserStatus.WITHDRAWN)
                .map(UserAccountRow::id)
                .toList();
    }
}
