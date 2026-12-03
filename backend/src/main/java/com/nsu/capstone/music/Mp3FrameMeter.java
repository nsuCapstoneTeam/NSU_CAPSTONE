package com.nsu.capstone.music;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;

/** MP3 길이를 프레임을 따라가며 잰다. 머리말에 적힌 길이는 믿지 않는다(ADR music_upload/04 §10). */
@RequiredArgsConstructor
class Mp3FrameMeter {

    private static final int HEADER_BYTES = 4;
    private static final int ID3V1_BYTES = 128;
    /** VBRI 표식은 side info와 상관없이 프레임 머리 뒤 32바이트에 있다. */
    private static final int VBRI_AT = HEADER_BYTES + 32;

    /** Xing·Info 표식에서 지연·패딩 칸까지의 거리 */
    private static final int LAME_DELAY_AT = 141;

    private static final int LAME_CRC_AT = 154;

    private static final int ALL_XING_FIELDS = 0x0F;
    private static final int ID3V2_HEADER_BYTES = 10;
    private static final int ID3V2_FOOTER_BYTES = 10;
    private static final int ID3V2_FOOTER_FLAG = 0x10;
    private static final int[] MPEG1_KBPS = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0};
    private static final int[] MPEG1_HZ = {44_100, 48_000, 32_000, 0};
    private static final int[] MPEG2_KBPS = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0};
    private static final int[] MPEG2_HZ = {22_050, 24_000, 16_000, 0};
    private static final int[] MPEG25_HZ = {11_025, 12_000, 8_000, 0};

    private final int maxId3v2Bytes;

    /** 길이(마이크로초). 받지 않는 MP3면 비어 있다. */
    OptionalLong measure(InputStream audio) throws IOException {
        InputStream in = new BufferedInputStream(audio);
        long samples = 0;
        int sampleRate = 0;
        int trimmedSamples = 0;
        byte[] header = in.readNBytes(HEADER_BYTES);
        if (startsWith(header, "ID3")) {
            if (!skipId3v2(in)) {
                return OptionalLong.empty();
            }
            header = in.readNBytes(HEADER_BYTES);
        }
        while (header.length > 0) {
            if (startsWith(header, "TAG")) {
                if (!isLastId3v1(in)) {
                    return OptionalLong.empty();
                }
                break;
            }
            Frame frame = Frame.parse(header);
            if (frame == null || (sampleRate != 0 && frame.sampleRate() != sampleRate)) {
                return OptionalLong.empty();
            }
            byte[] bytes = Arrays.copyOf(header, frame.length());
            int bodyLength = frame.length() - HEADER_BYTES;
            if (in.readNBytes(bytes, HEADER_BYTES, bodyLength) < bodyLength) {
                return OptionalLong.empty();
            }
            boolean isFirstFrame = sampleRate == 0;
            sampleRate = frame.sampleRate();
            if (isFirstFrame && isXingFrame(bytes)) {
                trimmedSamples = lameTrimmedSamples(bytes);
            } else if (!isFirstFrame || !matches(bytes, VBRI_AT, "VBRI")) {
                samples += frame.samples();
            }
            header = in.readNBytes(HEADER_BYTES);
        }
        if (samples == 0) {
            return OptionalLong.empty();
        }
        long audible = trimmedSamples < samples ? samples - trimmedSamples : samples;
        return OptionalLong.of(audible * 1_000_000 / sampleRate);
    }

    private static boolean isXingFrame(byte[] frame) {
        int marker = xingMarkerAt(frame);
        return matches(frame, marker, "Xing") || matches(frame, marker, "Info");
    }

    private static int xingMarkerAt(byte[] frame) {
        return HEADER_BYTES + sideInfoLength(frame);
    }

    /** LAME 확장 머리말에 적힌 인코더 지연과 끝 패딩의 합(각 12비트). */
    private static int lameTrimmedSamples(byte[] frame) {
        int marker = xingMarkerAt(frame);
        // 플래그 네 칸이 모두 있어야 LAME 확장 머리말이 아래 자리에 온다. 낮은 비트레이트의 프레임은 플래그 칸 전에 끝난다
        if (marker + 7 >= frame.length
                || (frame[marker + 7] & ALL_XING_FIELDS) != ALL_XING_FIELDS
                || !hasValidTagCrc(frame, marker + LAME_CRC_AT)) {
            return 0;
        }
        int at = marker + LAME_DELAY_AT;
        int delay = (frame[at] & 0xFF) << 4 | (frame[at + 1] & 0xF0) >>> 4;
        int padding = (frame[at + 1] & 0x0F) << 8 | (frame[at + 2] & 0xFF);
        return delay + padding;
    }

    /** 프레임 머리 바로 뒤 side info의 길이. Xing·Info 표식은 그 뒤에 온다. */
    private static int sideInfoLength(byte[] header) {
        boolean isMpeg1 = (header[1] & 0x18) >>> 3 == 3;
        boolean isMono = (header[3] & 0xC0) >>> 6 == 3;
        if (isMpeg1) {
            return isMono ? 17 : 32;
        }
        return isMono ? 9 : 17;
    }

    /** 확장 머리말의 CRC-16(CRC-16/ARC)은 프레임 첫 바이트부터 CRC 칸 직전까지를 덮는다. */
    private static boolean hasValidTagCrc(byte[] frame, int crcAt) {
        if (crcAt + 2 > frame.length) {
            return false;
        }
        int crc = 0;
        for (int index = 0; index < crcAt; index++) {
            crc ^= frame[index] & 0xFF;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
            }
        }
        return crc == ((frame[crcAt] & 0xFF) << 8 | (frame[crcAt + 1] & 0xFF));
    }

    private static boolean matches(byte[] bytes, int offset, String marker) {
        return offset + marker.length() <= bytes.length
                && new String(bytes, offset, marker.length(), ISO_8859_1).equals(marker);
    }

    private static boolean startsWith(byte[] header, String marker) {
        return header.length == HEADER_BYTES && matches(header, 0, marker);
    }

    /** 태그 머리의 앞 4바이트를 읽은 뒤에 부른다. 태그가 잘려 있으면 false다. */
    private boolean skipId3v2(InputStream in) throws IOException {
        byte[] rest = in.readNBytes(ID3V2_HEADER_BYTES - HEADER_BYTES);
        if (rest.length < ID3V2_HEADER_BYTES - HEADER_BYTES) {
            return false;
        }
        boolean hasFooter = (rest[1] & ID3V2_FOOTER_FLAG) != 0;
        int tagSize = syncsafe(rest, 2);
        if (tagSize > maxId3v2Bytes) {
            return false;
        }
        int skipLength = tagSize + (hasFooter ? ID3V2_FOOTER_BYTES : 0);
        return in.readNBytes(skipLength).length == skipLength;
    }

    private static int syncsafe(byte[] bytes, int offset) {
        return (bytes[offset] & 0x7F) << 21
                | (bytes[offset + 1] & 0x7F) << 14
                | (bytes[offset + 2] & 0x7F) << 7
                | (bytes[offset + 3] & 0x7F);
    }

    /** ID3v1 태그는 정확히 128바이트이고 파일의 끝이어야 한다. */
    private static boolean isLastId3v1(InputStream in) throws IOException {
        int rest = ID3V1_BYTES - HEADER_BYTES;
        return in.readNBytes(rest).length == rest && in.read() == -1;
    }

    /** 동기 11비트와 Layer III. MPEG 버전과 CRC 유무는 가리지 않는다. */
    static boolean startsLayer3Frame(byte[] head) {
        return head.length >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xE6) == 0xE2;
    }

    private record Frame(int length, int samples, int sampleRate) {

        static Frame parse(byte[] header) {
            if (header.length < HEADER_BYTES || !startsLayer3Frame(header)) {
                return null;
            }
            int version = (header[1] & 0x18) >>> 3;
            if (version == 1) {
                return null;
            }
            boolean isMpeg1 = version == 3;
            int kbps = (isMpeg1 ? MPEG1_KBPS : MPEG2_KBPS)[(header[2] & 0xF0) >>> 4];
            int[] rates = switch (version) {
                case 3 -> MPEG1_HZ;
                case 2 -> MPEG2_HZ;
                default -> MPEG25_HZ;
            };
            int hz = rates[(header[2] & 0x0C) >>> 2];
            if (kbps == 0 || hz == 0) {
                return null;
            }
            int samples = isMpeg1 ? 1152 : 576;
            int padding = (header[2] & 0x02) >>> 1;
            return new Frame(samples / 8 * kbps * 1000 / hz + padding, samples, hz);
        }
    }
}
