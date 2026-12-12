package com.nsu.capstone.global.image;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** 저장할 JPEG는 만든 뒤 바뀌지 않는다(ADR event_stage_plan/00 C4). */
class NormalizedImageTest {

    @Test
    void byte_배열을_돌려주는_공개_메서드가_없다() {
        assertThat(Arrays.stream(NormalizedImage.class.getMethods()))
                .noneMatch(method -> method.getReturnType() == byte[].class);
    }

    @Test
    void 스트림으로_읽은_바이트를_바꿔도_다시_연_스트림은_같다() throws Exception {
        NormalizedImage image = new NormalizedImage(new byte[] {1, 2, 3}, 1, 1);

        byte[] first = image.openStream().readAllBytes();
        first[0] = 9;

        assertThat(image.openStream().readAllBytes()).containsExactly(1, 2, 3);
        assertThat(image.byteSize()).isEqualTo(3);
    }

    @Test
    void 생성자는_global_image_밖에_공개하지_않는다() {
        assertThat(Arrays.stream(NormalizedImage.class.getDeclaredConstructors()))
                .noneMatch(constructor -> Modifier.isPublic(constructor.getModifiers()));
    }
}
