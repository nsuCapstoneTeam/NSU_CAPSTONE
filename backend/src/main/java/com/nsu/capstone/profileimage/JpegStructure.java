package com.nsu.capstone.profileimage;

/**
 * 디코더를 부르기 전에 JPEG의 마커만 훑는다. JDK 디코더는 잘린 파일도 경고만 남기고 읽으므로 EOI를 직접 확인한다.
 *
 * @param complete 첫 EOI까지 있다. EOI 뒤에 붙은 데이터(모션 포토 등)는 보지 않는다
 * @param components 색 성분 수. 4면 CMYK·YCCK다
 * @param scans SOS 마커 수. 디코딩 시간이 이 수에 비례한다
 */
record JpegStructure(boolean complete, int components, int scans) {

    private static final int START_OF_SCAN = 0xDA;
    private static final int END_OF_IMAGE = 0xD9;

    static JpegStructure of(byte[] jpeg) {
        int components = 0;
        int scans = 0;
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
                return new JpegStructure(true, components, scans);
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
            position += Math.max(2, unsigned(jpeg, position) << 8 | unsigned(jpeg, position + 1));
        }
        return new JpegStructure(false, components, scans);
    }

    /** 00은 압축 데이터 안의 FF, 나머지는 길이 칸이 없는 마커다. */
    private static boolean hasNoPayload(int code) {
        return code == 0x00 || code == 0x01 || code >= 0xD0 && code <= 0xD8;
    }

    private static boolean isStartOfFrame(int code) {
        return code >= 0xC0 && code <= 0xCF && code != 0xC4 && code != 0xC8 && code != 0xCC;
    }

    private static int unsigned(byte[] bytes, int index) {
        return bytes[index] & 0xFF;
    }
}
