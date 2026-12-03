package com.nsu.capstone.music;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 파일 내용의 SHA-256. 소문자 16진수 64자로 든다. */
record Sha256(String hex) {

    static Sha256 of(IncomingFile file) throws IOException {
        MessageDigest digest = newDigest();
        try (InputStream content = new DigestInputStream(file.content().getInputStream(), digest)) {
            content.transferTo(OutputStream.nullOutputStream());
        }
        return new Sha256(HexFormat.of().formatHex(digest.digest()));
    }

    static Sha256 of(byte[] content) {
        return new Sha256(HexFormat.of().formatHex(newDigest().digest(content)));
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없다", e);
        }
    }
}
