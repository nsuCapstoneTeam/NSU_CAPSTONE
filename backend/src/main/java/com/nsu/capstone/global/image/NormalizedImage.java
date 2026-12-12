package com.nsu.capstone.global.image;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 다시 그린 JPEG. global/image 밖에서는 만들 수 없고 바이트를 바꿀 수 없다. 배열 참조를 밖으로 주지 않고 읽기 전용 스트림과 길이만 연다.
 * 사본을 만들지 않아 메모리가 늘지 않는다(ADR event_stage_plan/00 D4 "타입 스케치").
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class NormalizedImage {

    private final byte[] jpeg;
    private final int width;
    private final int height;

    /** 열 때마다 처음부터 읽는 새 스트림. 저장소가 재시도해도 같은 바이트를 읽는다 */
    public InputStream openStream() {
        return new ByteArrayInputStream(jpeg);
    }

    public int byteSize() {
        return jpeg.length;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }
}
