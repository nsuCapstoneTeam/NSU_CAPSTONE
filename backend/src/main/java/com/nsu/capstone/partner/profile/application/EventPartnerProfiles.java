package com.nsu.capstone.partner.profile.application;

import com.nsu.capstone.partner.profile.repository.EventPartnerProfileRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 다른 모듈이 EVENT_PARTNER 프로필을 여러 명 한꺼번에 읽는 입구. 본인 프로필 하나를 읽고 쓰는
 * {@link EventPartnerProfileService}와 따로 둔다.
 */
@Component
@RequiredArgsConstructor
public class EventPartnerProfiles {

    private final EventPartnerProfileRepository repository;

    /** 프로필이 있는 사용자마다 다른 사람에게 보여 줄 이름을 돌려준다. 프로필이 없는 사용자는 맵에 없다. */
    public Map<UUID, String> displayNames(Collection<UUID> userIds) {
        Map<UUID, String> names = new HashMap<>();
        repository.findNames(userIds).forEach(row -> names.put(row.userId(), row.organization()));
        return names;
    }
}
