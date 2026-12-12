package com.nsu.capstone.verification.evidence.wish;

import com.nsu.capstone.trust.profile.domain.VerificationType;
import java.time.Instant;

/** 저장한 희망 항목 하나. */
record Wish(VerificationType verificationType, Instant wishedAt) {}
