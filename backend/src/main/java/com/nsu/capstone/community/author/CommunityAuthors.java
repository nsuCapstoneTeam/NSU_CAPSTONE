package com.nsu.capstone.community.author;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.text.LikePattern;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.repository.UserAccountRow;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글과 게시판이 함께 쓰는 작성자 규칙(10 행사 댓글 API §2·§4.1, 14 게시판 API §2·§4.1). 두 메서드 모두 호출자의
 * 트랜잭션 안에서만 부른다. 트랜잭션 밖에서 부르면 바로 실패한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommunityAuthors {

    private static final int ACCOUNT_BATCH = 1000;

    /** 작성자 후보가 이 수를 넘으면 경고한다. 후보 id 배열이 커지고 `users` 확인이 길어진다(ADR board_posts/03). */
    private static final int CANDIDATE_WARNING = 10_000;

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

    /**
     * 표시 이름(14 §4.1)이 패턴에 맞는 작성자의 id. 탈퇴한 계정과 프로필이 없는 작성자는 이름이 없으므로 빠진다. 호출자의
     * 스냅숏에서 읽는다(게시판 검색, 14 §13.4).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> idsNamedLike(LikePattern pattern) {
        List<UUID> artistCandidates = artistProfiles.idsWithNameLike(pattern);
        List<UUID> partnerCandidates = partnerProfiles.idsWithDisplayNameLike(pattern);
        int candidateCount = artistCandidates.size() + partnerCandidates.size();
        if (candidateCount > CANDIDATE_WARNING) {
            // 후보 수만 남긴다. 검색어와 이름은 개인정보를 담을 수 있다
            log.warn("게시글 검색의 작성자 후보가 많다: {}명", candidateCount);
        }
        Set<UUID> ids = new HashSet<>(namedLike(artistCandidates, UserRole.ARTIST));
        ids.addAll(namedLike(partnerCandidates, UserRole.EVENT_PARTNER));
        return ids;
    }

    /** 프로필이 맞은 사용자 중 그 역할의, 탈퇴하지 않은 계정만 남긴다. */
    private Set<UUID> namedLike(List<UUID> profileUserIds, UserRole role) {
        return accounts(profileUserIds).stream()
                .filter(row -> row.role() == role && row.status() != UserStatus.WITHDRAWN)
                .map(UserAccountRow::id)
                .collect(Collectors.toSet());
    }

    /** 후보가 많아도 한 문장의 바인딩이 커지지 않게 나눠 읽는다. */
    private List<UserAccountRow> accounts(List<UUID> userIds) {
        List<UserAccountRow> rows = new ArrayList<>();
        for (int from = 0; from < userIds.size(); from += ACCOUNT_BATCH) {
            rows.addAll(users.findAllByIdIn(userIds.subList(from, Math.min(from + ACCOUNT_BATCH, userIds.size()))));
        }
        return rows;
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
