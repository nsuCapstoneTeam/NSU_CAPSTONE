package com.nsu.capstone.admin.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import java.util.regex.Pattern;

/** 제시한 키의 SHA-256. DB에는 이 해시만 있다. 형식은 `nsuadm_` + base64url 43자이고, 형식 밖 값은 DB를 보지 않는다. */
final class AdminKeyDigest {

    private static final Pattern FORMAT = Pattern.compile("nsuadm_[A-Za-z0-9_-]{43}");

    private AdminKeyDigest() {}

    static Optional<byte[]> digestOf(String presented) {
        if (!FORMAT.matcher(presented).matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(MessageDigest.getInstance("SHA-256").digest(presented.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없다", e);
        }
    }
}
