package com.nsu.capstone.partner.savedartist.application;

import java.time.Instant;
import java.util.UUID;

/** 목록 항목 한 건. */
public record SavedArtistView(UUID artistId, Instant savedAt) {}
