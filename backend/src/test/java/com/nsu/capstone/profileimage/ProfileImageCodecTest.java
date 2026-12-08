package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 이미지 처리(ADR profile_image/00 테스트 기준 I). */
class ProfileImageCodecTest {

    private final ProfileImageCodec codec = new ProfileImageCodec();

    @ParameterizedTest(name = "{0} {1}x{2} -> {3}x{4}")
    @CsvSource({
        "jpeg, 1000, 500, 512, 256",
        "png, 300, 3000, 51, 512",
        "jpeg, 100, 50, 100, 50",
        "png, 512, 512, 512, 512",
        "jpeg, 4000, 1, 512, 1",
    })
    void 긴_변_512px_이하의_JPEG로_바꾸고_작은_이미지는_키우지_않는다(
            String format, int width, int height, int expectedWidth, int expectedHeight) {
        NormalizedImage result = codec.normalize(encode(filled(width, height, Color.BLUE), format));

        assertThat(result.jpeg()).startsWith(0xFF, 0xD8, 0xFF);
        assertThat(result.width()).isEqualTo(expectedWidth);
        assertThat(result.height()).isEqualTo(expectedHeight);
        BufferedImage stored = decode(result.jpeg());
        assertThat(stored.getWidth()).isEqualTo(expectedWidth);
        assertThat(stored.getHeight()).isEqualTo(expectedHeight);
        assertColor(stored, expectedWidth / 2, expectedHeight / 2, Color.BLUE);
    }

    @Test
    void 투명_영역은_흰_배경이_된다() {
        BufferedImage transparent = new BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB);

        NormalizedImage result = codec.normalize(encode(transparent, "png"));

        assertColor(decode(result.jpeg()), 10, 10, Color.WHITE);
    }

    static BufferedImage filled(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        return image;
    }

    static byte[] encode(BufferedImage image, String format) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            assertThat(ImageIO.write(image, format, bytes)).as("%s writer", format).isTrue();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static BufferedImage decode(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** JPEG는 손실 압축이라 채널마다 조금의 차이를 허용한다. */
    static void assertColor(BufferedImage image, int x, int y, Color expected) {
        Color actual = new Color(image.getRGB(x, y));
        assertThat(actual.getRed()).isBetween(expected.getRed() - 12, expected.getRed() + 12);
        assertThat(actual.getGreen()).isBetween(expected.getGreen() - 12, expected.getGreen() + 12);
        assertThat(actual.getBlue()).isBetween(expected.getBlue() - 12, expected.getBlue() + 12);
    }
}
