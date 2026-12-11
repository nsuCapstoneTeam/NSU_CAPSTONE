package com.nsu.capstone.partner.savedartist.repository;

import java.time.Instant;
import java.util.UUID;

/** 목록 한 쪽의 저장 한 건. 아티스트와 처음 저장한 시각이다. */
public record SavedArtistRow(UUID artistId, Instant savedAt) {}
