package com.nsu.capstone.partner.savedartist.application;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.profileimage.ProfileImageUrl;
import com.nsu.capstone.trust.profile.domain.TrustProfile;
import java.time.Instant;
import java.util.UUID;

/** 목록 항목 한 건. 프로필이 없으면 {@code profile}이, 이미지가 없거나 서명하지 못했으면 {@code profileImageUrl}이 null이다. */
public record SavedArtistView(
        UUID artistId,
        Instant savedAt,
        SavedArtistProfile profile,
        ProfileImageUrl profileImageUrl,
        TrustProfile trustProfile) {}
