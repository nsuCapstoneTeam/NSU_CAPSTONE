package com.nsu.capstone.partner.savedartist.presentation.dto;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.profileimage.ProfileImageUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 마이페이지 카드용 요약(계약 18 §2.2). 값의 규칙은 09 §3 열람 응답의 같은 필드와 같다. */
public record SavedArtistCard(
        @Schema(types = {"string", "null"}) String name,
        @Schema(types = {"string", "null"}) ProfileImageUrl profileImageUrl,
        List<String> artistTypes,
        List<String> genres,
        List<String> regionCodes,
        @Schema(types = {"integer", "null"}) Long feeMin,
        @Schema(types = {"integer", "null"}) Long feeMax) {

    /** 프로필이 없으면 09 §3의 빈 값이다. 이미지는 프로필과 따로 있다. */
    public static SavedArtistCard of(SavedArtistProfile profile, ProfileImageUrl profileImageUrl) {
        if (profile == null) {
            return new SavedArtistCard(null, profileImageUrl, List.of(), List.of(), List.of(), null, null);
        }
        return new SavedArtistCard(
                profile.name(),
                profileImageUrl,
                profile.artistTypes().stream().map(Enum::name).toList(),
                profile.genres().stream().map(Enum::name).toList(),
                List.copyOf(profile.regionCodes()),
                profile.fee() == null ? null : profile.fee().min(),
                profile.fee() == null ? null : profile.fee().max());
    }
}
