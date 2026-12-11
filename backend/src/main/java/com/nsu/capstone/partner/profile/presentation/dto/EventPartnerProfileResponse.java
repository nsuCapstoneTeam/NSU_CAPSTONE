package com.nsu.capstone.partner.profile.presentation.dto;

import com.nsu.capstone.partner.profile.repository.StoredProfile;
import com.nsu.capstone.profileimage.ProfileImageUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 조회·수정 응답(05 §3). 프로필이 없으면 {@link #empty()}다. */
public record EventPartnerProfileResponse(
        @Schema(types = {"string", "null"}) String name,
        @Schema(types = {"string", "null"}) String organization,
        @Schema(types = {"string", "null"}) String bio,
        List<String> eventTypes,
        List<String> regionCodes,
        @Schema(types = {"string", "null"}) String updatedAt,
        @Schema(types = {"string", "null"}) ProfileImageUrl profileImageUrl) {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    public static EventPartnerProfileResponse empty(ProfileImageUrl profileImageUrl) {
        return new EventPartnerProfileResponse(null, null, null, List.of(), List.of(), null, profileImageUrl);
    }

    public static EventPartnerProfileResponse from(StoredProfile profile, ProfileImageUrl profileImageUrl) {
        return new EventPartnerProfileResponse(
                profile.name(),
                profile.organization(),
                profile.bio(),
                profile.eventTypes(),
                profile.regionCodes(),
                TIMESTAMP.format(profile.updatedAt().atZone(ZONE)),
                profileImageUrl);
    }
}
