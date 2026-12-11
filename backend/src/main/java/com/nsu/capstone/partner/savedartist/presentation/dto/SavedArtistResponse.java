package com.nsu.capstone.partner.savedartist.presentation.dto;

import com.nsu.capstone.partner.savedartist.application.SavedArtistView;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** 목록 항목(계약 18 §2.2). */
public record SavedArtistResponse(UUID artistId, String savedAt) {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    public static SavedArtistResponse from(SavedArtistView view) {
        return new SavedArtistResponse(
                view.artistId(), TIMESTAMP.format(view.savedAt().atZone(ZONE)));
    }
}
