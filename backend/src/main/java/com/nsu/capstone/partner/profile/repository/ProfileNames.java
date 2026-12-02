package com.nsu.capstone.partner.profile.repository;

import java.util.UUID;

/** event_partner_profiles에서 이름 두 칸만 읽은 결과. 본문·지역 같은 다른 칸은 읽지 않는다. */
public record ProfileNames(UUID userId, String name, String organization) {}
