package com.nsu.capstone.comment.application;

import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.repository.UserAccountRow;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link AuthorNames}를 계정(역할)과 프로필(이름)에서 읽어 잇는 어댑터. */
@Component
@RequiredArgsConstructor
class ProfileAuthorNames implements AuthorNames {

    private final UserRepository users;
    private final EventPartnerProfiles partnerProfiles;
    private final ArtistProfiles artistProfiles;

    @Override
    public Map<UUID, AuthorName> find(Collection<UUID> authorIds) {
        List<UserAccountRow> accounts = users.findAllByIdIn(authorIds);
        // 탈퇴한 작성자는 프로필이 남아 있어도 이름을 보이지 않는다(10 계약 §4.1)
        Map<UUID, String> profileNames =
                new HashMap<>(partnerProfiles.displayNames(ids(accounts, UserRole.EVENT_PARTNER)));
        artistProfiles
                .findByArtistIds(ids(accounts, UserRole.ARTIST))
                .forEach((id, profile) -> profileNames.put(id, profile.name()));
        Map<UUID, AuthorName> names = new HashMap<>();
        accounts.forEach(
                account -> names.put(account.id(), new AuthorName(account.role(), profileNames.get(account.id()))));
        return names;
    }

    private static List<UUID> ids(List<UserAccountRow> accounts, UserRole role) {
        return accounts.stream()
                .filter(account -> account.role() == role && account.status() != UserStatus.WITHDRAWN)
                .map(UserAccountRow::id)
                .toList();
    }
}
