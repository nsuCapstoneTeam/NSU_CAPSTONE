package com.nsu.capstone.music;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** 테스트가 손으로 만드는 MP3 프레임. 소리 없는 프레임이고 머리 4바이트만 뜻이 있다. */
final class Mp3Frames {

    /** MPEG-1 Layer III, 128kbps, 44.1kHz, 스테레오, CRC 없음. 프레임 길이 417바이트 */
    static final byte[] MPEG1_128K_44K = {(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00};

    static final int MPEG1_128K_44K_LENGTH = 417;

    /** MPEG-2 Layer III, 64kbps, 22.05kHz, 모노, CRC 없음. 프레임 길이 208바이트 */
    static final byte[] MPEG2_64K_22K_MONO = {(byte) 0xFF, (byte) 0xF3, (byte) 0x80, (byte) 0xC0};

    static final int MPEG2_64K_22K_MONO_LENGTH = 208;

    /** MPEG-2.5 Layer III, 64kbps, 11.025kHz, 모노, CRC 없음. 프레임 길이 417바이트 */
    static final byte[] MPEG25_64K_11K_MONO = {(byte) 0xFF, (byte) 0xE3, (byte) 0x80, (byte) 0xC0};

    static final int MPEG25_64K_11K_MONO_LENGTH = 417;

    private Mp3Frames() {}

    static byte[] frame(byte[] header, int length) {
        byte[] frame = new byte[length];
        System.arraycopy(header, 0, frame, 0, header.length);
        return frame;
    }

    /** 본문이 0으로 채워진 ID3v2 태그. 크기는 syncsafe 정수이고, footer 플래그(0x10)가 있으면 footer 10바이트를 붙인다. */
    static byte[] id3v2(int major, int flags, int bodyLength) {
        byte[] header = {
            'I',
            'D',
            '3',
            (byte) major,
            0,
            (byte) flags,
            (byte) ((bodyLength >>> 21) & 0x7F),
            (byte) ((bodyLength >>> 14) & 0x7F),
            (byte) ((bodyLength >>> 7) & 0x7F),
            (byte) (bodyLength & 0x7F)
        };
        int footerLength = (flags & 0x10) != 0 ? 10 : 0;
        return concat(header, new byte[bodyLength], new byte[footerLength]);
    }

    /** MPEG-1 스테레오 side info(32바이트) 뒤에 표식이 오는 머리말 프레임 */
    static byte[] headerFrame(String marker) {
        byte[] frame = frame(MPEG1_128K_44K, MPEG1_128K_44K_LENGTH);
        byte[] text = marker.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(text, 0, frame, 4 + 32, text.length);
        return frame;
    }

    /**
     * LAME 확장 머리말이 있는 Info 프레임(MPEG-1 스테레오). Xing·Info 플래그 네 개를 모두 켜면 확장은 표식 뒤 120바이트에,
     * 지연·패딩(12비트씩)은 확장 21바이트 뒤에, CRC-16은 표식 뒤 154바이트에 있다.
     */
    static byte[] lameFrame(int delay, int padding) {
        return lameFrame(delay, padding, 0x0F);
    }

    static byte[] lameFrame(int delay, int padding, int xingFlags) {
        byte[] frame = headerFrame("Info");
        int marker = 4 + 32;
        frame[marker + 7] = (byte) xingFlags;
        byte[] version = "LAME3.100".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(version, 0, frame, marker + 120, version.length);
        frame[marker + 141] = (byte) (delay >>> 4);
        frame[marker + 142] = (byte) ((delay << 4) | (padding >>> 8));
        frame[marker + 143] = (byte) padding;
        int crc = crc16(frame, marker + 154);
        frame[marker + 154] = (byte) (crc >>> 8);
        frame[marker + 155] = (byte) crc;
        return frame;
    }

    /** CRC-16/ARC(다항식 0x8005를 뒤집은 0xA001, 초깃값 0). LAME이 머리말에 쓰는 방식이다. */
    private static int crc16(byte[] bytes, int length) {
        int crc = 0;
        for (int index = 0; index < length; index++) {
            crc ^= bytes[index] & 0xFF;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
            }
        }
        return crc;
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    static byte[] repeat(byte[] frame, int count) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int index = 0; index < count; index++) {
            out.writeBytes(frame);
        }
        return out.toByteArray();
    }
}
