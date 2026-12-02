package com.nsu.capstone.music;

import java.io.ByteArrayOutputStream;

/** 테스트가 손으로 만드는 MP3 프레임. 소리 없는 프레임이고 머리 4바이트만 뜻이 있다. */
final class Mp3Frames {

    /** MPEG-1 Layer III, 128kbps, 44.1kHz, 스테레오, CRC 없음. 프레임 길이 417바이트 */
    static final byte[] MPEG1_128K_44K = {(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00};

    static final int MPEG1_128K_44K_LENGTH = 417;

    private Mp3Frames() {}

    static byte[] frame(byte[] header, int length) {
        byte[] frame = new byte[length];
        System.arraycopy(header, 0, frame, 0, header.length);
        return frame;
    }

    static byte[] repeat(byte[] frame, int count) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int index = 0; index < count; index++) {
            out.writeBytes(frame);
        }
        return out.toByteArray();
    }
}
