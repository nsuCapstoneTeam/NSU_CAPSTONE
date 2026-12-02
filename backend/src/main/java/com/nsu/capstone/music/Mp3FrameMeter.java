package com.nsu.capstone.music;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;

/** MP3 길이를 프레임을 따라가며 잰다. 머리말에 적힌 길이는 믿지 않는다(ADR music_upload/04 §10). */
@RequiredArgsConstructor
class Mp3FrameMeter {

    private static final int HEADER_BYTES = 4;
    private static final int[] MPEG1_KBPS = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0};
    private static final int[] MPEG1_HZ = {44_100, 48_000, 32_000, 0};

    private final int maxId3v2Bytes;

    /** 길이(마이크로초). 받지 않는 MP3면 비어 있다. */
    OptionalLong measure(InputStream audio) throws IOException {
        InputStream in = new BufferedInputStream(audio);
        long samples = 0;
        int sampleRate = 0;
        byte[] header = in.readNBytes(HEADER_BYTES);
        while (header.length > 0) {
            Frame frame = Frame.parse(header);
            if (frame == null) {
                return OptionalLong.empty();
            }
            in.skipNBytes(frame.length() - HEADER_BYTES);
            samples += frame.samples();
            sampleRate = frame.sampleRate();
            header = in.readNBytes(HEADER_BYTES);
        }
        return samples == 0 ? OptionalLong.empty() : OptionalLong.of(samples * 1_000_000 / sampleRate);
    }

    private record Frame(int length, int samples, int sampleRate) {

        static Frame parse(byte[] header) {
            if (header.length < HEADER_BYTES || (header[0] & 0xFF) != 0xFF || (header[1] & 0xFE) != 0xFA) {
                return null;
            }
            int kbps = MPEG1_KBPS[(header[2] & 0xF0) >>> 4];
            int hz = MPEG1_HZ[(header[2] & 0x0C) >>> 2];
            if (kbps == 0 || hz == 0) {
                return null;
            }
            int padding = (header[2] & 0x02) >>> 1;
            return new Frame(144 * kbps * 1000 / hz + padding, 1152, hz);
        }
    }
}
