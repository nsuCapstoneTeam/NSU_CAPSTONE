package com.nsu.capstone.partner.savedartist.presentation.dto;

import com.nsu.capstone.partner.savedartist.application.SavedArtistView;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** 목록 항목(계약 18 §2.2). {@code trustProfile}은 01 §4 조회 응답과 같은 객체다. */
public record SavedArtistResponse(UUID artistId, String savedAt, SavedArtistCard artist, TrustProfile trustProfile) {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    public static SavedArtistResponse from(SavedArtistView view) {
        return new SavedArtistResponse(
                view.artistId(),
                TIMESTAMP.format(view.savedAt().atZone(ZONE)),
                SavedArtistCard.of(view.profile(), view.profileImageUrl()),
                view.trustProfile());
    }
}
