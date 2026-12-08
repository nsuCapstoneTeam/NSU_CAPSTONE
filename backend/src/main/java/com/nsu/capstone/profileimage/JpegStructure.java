package com.nsu.capstone.profileimage;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * 디코더를 부르기 전에 JPEG의 마커만 훑는다. JDK 디코더는 잘린 파일도 경고만 남기고 읽으므로 EOI를 직접 확인한다.
 *
 * @param complete 예약 마커 없이 첫 EOI까지 있다. EOI 뒤에 붙은 데이터(모션 포토 등)는 보지 않는다
 * @param components 색 성분 수. 4면 CMYK·YCCK다
 * @param scans SOS 마커 수. 디코딩 시간이 이 수에 비례한다
 * @param orientation EXIF 방향(1~8). 없거나 읽을 수 없으면 1
 */
record JpegStructure(boolean complete, int components, int scans, int orientation) {

    private static final int APP1 = 0xE1;
    private static final int ORIENTATION_TAG = 0x0112;

    private static final int START_OF_SCAN = 0xDA;
    private static final int END_OF_IMAGE = 0xD9;

    static JpegStructure of(byte[] jpeg) {
        int components = 0;
        int scans = 0;
        int orientation = 1;
        int position = 2; // SOI 다음
        while (position + 1 < jpeg.length) {
            // 압축 데이터와 마커 앞 쓰레기 바이트는 디코더처럼 다음 FF까지 건너뛴다
            if (unsigned(jpeg, position) != 0xFF || unsigned(jpeg, position + 1) == 0xFF) {
                position++;
                continue;
            }
            int code = unsigned(jpeg, position + 1);
            position += 2;
            if (code == END_OF_IMAGE) {
                return new JpegStructure(true, components, scans, orientation);
            }
            // 디코더는 예약 마커를 버리고 계속 읽는데, 여기서 길이만큼 건너뛰면 그 안의 scan을 놓친다
            if (isReserved(code)) {
                break;
            }
            if (code == START_OF_SCAN) {
                scans++;
            }
            if (hasNoPayload(code) || position + 1 >= jpeg.length) {
                continue;
            }
            if (isStartOfFrame(code) && position + 7 < jpeg.length) {
                components = unsigned(jpeg, position + 7);
            }
            int length = Math.max(2, unsigned(jpeg, position) << 8 | unsigned(jpeg, position + 1));
            if (code == APP1 && orientation == 1) {
                orientation = exifOrientation(jpeg, position + 2, Math.min(jpeg.length, position + length));
            }
            position += length;
        }
        return new JpegStructure(false, components, scans, orientation);
    }

    /** APP1의 TIFF 머리에서 IFD0의 방향 태그만 읽는다. 깨진 EXIF는 거절 사유가 아니라 "방향 없음"이다. */
    private static int exifOrientation(byte[] jpeg, int start, int end) {
        int tiffStart = start + 6; // "Exif\0\0"
        if (tiffStart + 8 > end || !new String(jpeg, start, 6, StandardCharsets.ISO_8859_1).equals("Exif\0\0")) {
            return 1;
        }
        ByteBuffer tiff = ByteBuffer.wrap(jpeg, tiffStart, end - tiffStart).slice();
        if (tiff.get(0) == 'I') {
            tiff.order(ByteOrder.LITTLE_ENDIAN);
        }
        try {
            int directory = tiff.getInt(4);
            for (int i = 0; i < Short.toUnsignedInt(tiff.getShort(directory)); i++) {
                int entry = directory + 2 + i * 12;
                if (Short.toUnsignedInt(tiff.getShort(entry)) == ORIENTATION_TAG) {
                    int value = Short.toUnsignedInt(tiff.getShort(entry + 8));
                    return value >= 1 && value <= 8 ? value : 1;
                }
            }
        } catch (IndexOutOfBoundsException e) {
            return 1;
        }
        return 1;
    }

    /** 00은 압축 데이터 안의 FF, 나머지는 길이 칸이 없는 마커다. */
    private static boolean hasNoPayload(int code) {
        return code == 0x00 || code == 0x01 || code >= 0xD0 && code <= 0xD8;
    }

    /** 02~BF, DE(DHP), DF(EXP), F0~FD(JPGn). 정상 파일에는 없다. */
    private static boolean isReserved(int code) {
        return code >= 0x02 && code <= 0xBF || code == 0xDE || code == 0xDF || code >= 0xF0 && code <= 0xFD;
    }

    private static boolean isStartOfFrame(int code) {
        return code >= 0xC0 && code <= 0xCF && code != 0xC4 && code != 0xC8 && code != 0xCC;
    }

    private static int unsigned(byte[] bytes, int index) {
        return bytes[index] & 0xFF;
    }
}
