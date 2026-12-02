package com.nsu.capstone.admin.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;

/** 제시한 키의 SHA-256. DB에는 이 해시만 있다. */
final class AdminKeyDigest {

    private AdminKeyDigest() {}

    static Optional<byte[]> digestOf(String presented) {
        try {
            return Optional.of(MessageDigest.getInstance("SHA-256").digest(presented.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없다", e);
        }
    }
}
