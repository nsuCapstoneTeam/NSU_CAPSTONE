package com.nsu.capstone.music;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import com.nsu.capstone.trust.profile.application.VerificationSource;
import com.nsu.capstone.trust.profile.domain.VerificationItem;
import com.nsu.capstone.trust.profile.domain.VerificationProvider;
import com.nsu.capstone.trust.profile.domain.VerificationType;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Trust Profile에 저작권 등록부 일치를 알리는 source(API 01 §4.3, §7). 등록부마다 {@code COPYRIGHT} 한 항목이다. */
@Component
@RequiredArgsConstructor
class MusicCopyrightVerificationSource implements VerificationSource {

    private final MusicTable table;

    @Override
    public Map<UUID, List<VerificationItem>> findVerifiedByArtistIds(Collection<UUID> artistIds) {
        if (artistIds.isEmpty()) {
            return Map.of();
        }
        return table.findMatchedRegistries(artistIds).stream()
                .collect(groupingBy(
                        MusicTable.MatchedRegistry::artistId,
                        mapping(matched -> copyright(matched.source()), toList())));
    }

    /** default를 두지 않아, 등록부가 늘면 컴파일 오류가 난다. */
    private static VerificationItem copyright(RegistrySource source) {
        VerificationProvider provider = switch (source) {
            case DEMO -> VerificationProvider.DEMO;
            case COPYRIGHT_COMMISSION -> VerificationProvider.COPYRIGHT_COMMISSION;
        };
        return new VerificationItem(VerificationType.COPYRIGHT, provider);
    }
}
