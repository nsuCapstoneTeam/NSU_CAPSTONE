package com.nsu.capstone.partner.profile.application;

import com.nsu.capstone.event.region.RegionNormalizer;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.partner.profile.repository.EventPartnerProfileRepository;
import com.nsu.capstone.partner.profile.repository.StoredProfile;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventPartnerProfileService {

    private final EventPartnerProfileRepository repository;
    private final RegionNormalizer regionNormalizer;
    private final Clock clock;
    private final AccountWriteAccess accountWriteAccess;

    /** 저장된 프로필. 없으면(저장 전이거나 삭제함) 비어 있다. */
    public Optional<StoredProfile> find(UUID userId) {
        return repository.find(userId);
    }

    @Transactional
    public StoredProfile save(UUID userId, ProfileContent content) {
        List<String> regionCodes = regionNormalizer.normalize(content.regionCodes());
        accountWriteAccess.requireNotWithdrawn(userId);
        return repository.upsert(
                userId,
                new ProfileContent(
                        content.name(), content.organization(), content.bio(), content.eventTypes(), regionCodes),
                clock.instant());
    }

    /** 프로필이 없어도 오류가 아니다(05 §1). */
    public void delete(UUID userId) {
        repository.delete(userId);
    }
}
