package com.nsu.capstone.offer.application;

import com.nsu.capstone.artist.profile.SavedArtistProfile;
import com.nsu.capstone.offer.repository.OfferRow;
import com.nsu.capstone.profileimage.ProfileImageUrl;
import com.nsu.capstone.trust.profile.domain.TrustProfile;

/**
 * 등록자 목록의 항목 하나. 프로필이 없으면 {@code profile}이, 이미지가 없거나 서명하지 못했으면 {@code profileImageUrl}이
 * null이다. {@code eventRevision}은 지금 행사의 revision이다.
 */
public record EventOfferView(
        OfferRow offer,
        long eventRevision,
        SavedArtistProfile profile,
        ProfileImageUrl profileImageUrl,
        TrustProfile trustProfile) {}
