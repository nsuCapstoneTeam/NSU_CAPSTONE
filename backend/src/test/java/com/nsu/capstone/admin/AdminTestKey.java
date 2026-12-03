package com.nsu.capstone.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** runbook "키 만들기"와 같은 모양의 시험용 키와 그 해시다. */
record AdminTestKey(String value, String digestHex) {

    private static final SecureRandom RANDOM = new SecureRandom();

    static AdminTestKey generate() {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        return of("nsuadm_" + Base64.getUrlEncoder().withoutPadding().encodeToString(random));
    }

    static AdminTestKey of(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return new AdminTestKey(value, HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    String bearer() {
        return "Bearer " + value;
    }
}
