package com.nsu.capstone.global.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 이미지 처리(ADR profile_image/00 테스트 기준 I, event_stage_plan/00 C2). 출력 512px 설정은 프로필 이미지의 값이다. */
@ExtendWith(OutputCaptureExtension.class)
public class ImageNormalizerTest {

    private static final ErrorCode FORMAT_ERROR = ErrorCode.UNSUPPORTED_PROFILE_IMAGE_FORMAT;
    private static final ErrorCode DIMENSIONS_ERROR = ErrorCode.PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE;

    private final ImageNormalizer codec = new ImageNormalizer(512, FORMAT_ERROR, DIMENSIONS_ERROR);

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

        assertThat(bytes(result)).startsWith(0xFF, 0xD8, 0xFF);
        assertThat(result.width()).isEqualTo(expectedWidth);
        assertThat(result.height()).isEqualTo(expectedHeight);
        BufferedImage stored = decode(bytes(result));
        assertThat(stored.getWidth()).isEqualTo(expectedWidth);
        assertThat(stored.getHeight()).isEqualTo(expectedHeight);
        assertColor(stored, expectedWidth / 2, expectedHeight / 2, Color.BLUE);
    }

    /** 출력 512px는 옮기기 전과 같은 간격으로 읽는다. 프로필 이미지의 동작이 바뀌지 않는다(ADR event_stage_plan/00 C2). */
    @ParameterizedTest(name = "{0}x{1}, 픽셀당 {2}바이트")
    @CsvSource({
        "100, 50, 4",
        "1000, 500, 4",
        "1024, 1024, 4",
        "2047, 2047, 12",
        "7000, 3500, 4",
        "8192, 1, 4",
        "7071, 7071, 8",
        "8192, 6103, 8",
        "4000, 3000, 3",
    })
    void 출력_512px의_건너뛰기_간격은_옮기기_전_식과_같다(int width, int height, int bytesPerPixel) {
        int before = Math.max(1, Math.max(width, height) / 1024);

        assertThat(ImageNormalizer.subsamplingStep(width, height, bytesPerPixel, 512))
                .isEqualTo(before);
    }

    /** 출력 2,048px면 같은 식으로는 5,000만 화소를 그대로 펼친다. 펼친 버퍼를 48MiB 이하로 묶는 가장 작은 간격을 쓴다(ADR event_stage_plan/00 D4). */
    @ParameterizedTest(name = "{0}x{1}, 픽셀당 {2}바이트")
    @CsvSource({
        "8000, 6000, 3",
        "8000, 6000, 8",
        "8000, 6000, 12",
        "8192, 6103, 8",
        "7071, 7071, 4",
        "4096, 3072, 4",
        "2048, 1536, 4",
        "2047, 100, 12",
        "8192, 1, 8",
    })
    void 출력_2048px는_펼친_버퍼가_48MiB_이하가_되는_가장_작은_간격이다(int width, int height, int bytesPerPixel) {
        long budget = 48L * 1024 * 1024;
        int step = ImageNormalizer.subsamplingStep(width, height, bytesPerPixel, 2048);

        assertThat(bufferBytes(width, height, bytesPerPixel, step)).isLessThanOrEqualTo(budget);
        int floor = Math.max(1, Math.max(width, height) / 4096);
        if (step > floor) {
            assertThat(bufferBytes(width, height, bytesPerPixel, step - 1)).isGreaterThan(budget);
        }
    }

    private static long bufferBytes(int width, int height, int bytesPerPixel, int step) {
        return (long) Math.ceilDiv(width, step) * Math.ceilDiv(height, step) * bytesPerPixel;
    }

    /**
     * 펼친 버퍼를 머리말이 아니라 디코더가 실제로 만든 이미지로 잰다. 투명색(tRNS)이 든 16비트 RGB와 회색+투명 PNG는 원본보다 큰 이미지를
     * 만든다(ADR event_stage_plan/00 C1).
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource
    void 출력_2048px에서_실제로_펼친_버퍼는_48MiB_이하다(String kind, byte[] png) {
        AtomicLong decodedBytes = new AtomicLong();
        ImageNormalizer observed = new ImageNormalizer(2048, FORMAT_ERROR, DIMENSIONS_ERROR) {
            @Override
            BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
                BufferedImage pixels = super.decodePixels(reader, param);
                decodedBytes.set(rasterBytes(pixels));
                return pixels;
            }
        };

        NormalizedImage result = observed.normalize(png);

        assertThat(decodedBytes.get()).isBetween(1L, 48L * 1024 * 1024);
        assertThat(Math.max(result.width(), result.height())).isLessThanOrEqualTo(2048);
    }

    static Stream<Arguments> 출력_2048px에서_실제로_펼친_버퍼는_48MiB_이하다() {
        return Stream.of(
                Arguments.of("RGB 8비트 8000x6000", rawPng(8000, 6000, 8, 2, null)),
                Arguments.of("RGBA 16비트 8000x6000", rawPng(8000, 6000, 16, 6, null)),
                Arguments.of("RGB 16비트 + tRNS 8000x6000", rawPng(8000, 6000, 16, 2, new byte[6])),
                Arguments.of("회색+투명 8비트 8000x6000", rawPng(8000, 6000, 8, 4, null)));
    }

    /** 디코더가 만든 이미지의 래스터 바이트. 회색+투명은 밝기를 지키려고 만드는 4바이트 사본까지 센다. */
    private static long rasterBytes(BufferedImage image) {
        DataBuffer buffer = image.getRaster().getDataBuffer();
        long bytes =
                (long) buffer.getSize() * buffer.getNumBanks() * (DataBuffer.getDataTypeSize(buffer.getDataType()) / 8);
        ColorModel model = image.getColorModel();
        if (model.getColorSpace().getType() == ColorSpace.TYPE_GRAY && model.hasAlpha()) {
            bytes += (long) image.getWidth() * image.getHeight() * 4;
        }
        return bytes;
    }

    /** 모든 픽셀이 0인 PNG. 메모리에 이미지를 만들지 않고 행을 하나씩 압축해 쓴다. */
    static byte[] rawPng(int width, int height, int bitDepth, int colorType, byte[] transparency) {
        int channels = switch (colorType) {
            case 0 -> 1;
            case 2 -> 3;
            case 4 -> 2;
            case 6 -> 4;
            default -> throw new IllegalArgumentException("지원하지 않는 색 유형: " + colorType);
        };
        byte[] row = new byte[1 + width * channels * bitDepth / 8];
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
            for (int y = 0; y < height; y++) {
                deflater.write(row);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        png.writeBytes(pngChunk(
                "IHDR",
                ByteBuffer.allocate(13)
                        .putInt(width)
                        .putInt(height)
                        .put((byte) bitDepth)
                        .put((byte) colorType)
                        .put((byte) 0)
                        .put((byte) 0)
                        .put((byte) 0)
                        .array()));
        if (transparency != null) {
            png.writeBytes(pngChunk("tRNS", transparency));
        }
        png.writeBytes(pngChunk("IDAT", compressed.toByteArray()));
        png.writeBytes(pngChunk("IEND", new byte[0]));
        return png.toByteArray();
    }

    private static byte[] pngChunk(String type, byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(ascii(type));
        crc.update(data);
        return ByteBuffer.allocate(12 + data.length)
                .putInt(data.length)
                .put(ascii(type))
                .put(data)
                .putInt((int) crc.getValue())
                .array();
    }

    @Test
    void 투명_영역은_흰_배경이_된다() {
        BufferedImage transparent = new BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB);

        NormalizedImage result = codec.normalize(encode(transparent, "png"));

        assertColor(decode(bytes(result)), 10, 10, Color.WHITE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void JPEG와_PNG가_아닌_파일은_형식_오류다(String kind, byte[] file) {
        assertRejected(file, FORMAT_ERROR);
    }

    static Stream<Arguments> JPEG와_PNG가_아닌_파일은_형식_오류다() {
        return Stream.of(
                Arguments.of("GIF", encode(filled(10, 10, Color.BLUE), "gif")),
                Arguments.of("BMP", encode(filled(10, 10, Color.BLUE), "bmp")),
                Arguments.of("WebP", ascii("RIFF\0\0\0\0WEBPVP8 ")),
                Arguments.of("HEIC", ascii("\0\0\0\30ftypheic\0\0\0\0mif1heic")),
                Arguments.of("PDF", ascii("%PDF-1.7")),
                Arguments.of("text", ascii("hello")),
                Arguments.of("빈 파일", new byte[0]));
    }

    /** 서버 결함이 "사용자 파일 문제"로만 보이지 않게 예외 종류를 남긴다. */
    @Test
    void 읽지_못한_파일은_예외_종류를_로그에_남긴다(CapturedOutput output) {
        assertThatThrownBy(() -> failingWith(new IllegalStateException("내부 오류"))
                        .normalize(encode(filled(8, 8, Color.BLUE), "png")))
                .isInstanceOf(BusinessException.class);

        assertThat(output.getAll()).contains("이미지를 읽지 못했다").contains("java.lang.IllegalStateException");
    }

    /** JDK는 디코딩 중의 OutOfMemoryError를 IIOException으로 감싼다. 파일 문제가 아니라 서버 문제라 400이 아니라 500으로 간다. */
    @Test
    void 원인이_Error면_서버_오류로_넘기고_ERROR로_남긴다() {
        Logger logger = (Logger) LoggerFactory.getLogger(ImageNormalizer.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThatThrownBy(() -> failingWith(new IIOException("읽기 실패", new OutOfMemoryError()))
                            .normalize(encode(filled(8, 8, Color.BLUE), "png")))
                    .isNotInstanceOf(BusinessException.class)
                    .hasCauseInstanceOf(IIOException.class);
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).contains("java.lang.OutOfMemoryError");
        });
    }

    private static ImageNormalizer failingWith(Exception failure) {
        return new ImageNormalizer(512, FORMAT_ERROR, DIMENSIONS_ERROR) {
            @Override
            BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
                if (failure instanceof IOException io) {
                    throw io;
                }
                throw (RuntimeException) failure;
            }
        };
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private void assertRejected(byte[] file, ErrorCode expected) {
        assertThatThrownBy(() -> codec.normalize(file))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    @ParameterizedTest
    @CsvSource({"8192, 1", "1, 8192", "7071, 7071"})
    void 긴_변_8192px와_50MP_안의_이미지는_받는다(int width, int height) {
        BufferedImage gray = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);

        NormalizedImage result = codec.normalize(encode(gray, "jpeg"));

        assertThat(Math.max(result.width(), result.height())).isEqualTo(512);
    }

    /** 머리말의 크기만 바꾼 파일이라, 디코딩까지 갔다면 크기 오류가 아니라 다른 결과가 난다. */
    @ParameterizedTest
    @CsvSource({"8193, 1", "1, 8193", "7072, 7071", "65000, 65000"})
    void 크기를_넘는_이미지는_머리말만_보고_거절한다(int width, int height) {
        assertRejected(jpegClaiming(width, height), DIMENSIONS_ERROR);
        assertRejected(pngClaiming(width, height), DIMENSIONS_ERROR);
    }

    /** 통째로 펼치면 입력 하나에 힙 수백 MiB가 든다(ADR D4 실측). 건너뛰며 읽는다. */
    @Test
    void 큰_이미지는_긴_변_2048px_아래로_건너뛰며_펼친다() {
        AtomicInteger decodedLongSide = new AtomicInteger();
        ImageNormalizer observed = new ImageNormalizer(512, FORMAT_ERROR, DIMENSIONS_ERROR) {
            @Override
            BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
                BufferedImage pixels = super.decodePixels(reader, param);
                decodedLongSide.set(Math.max(pixels.getWidth(), pixels.getHeight()));
                return pixels;
            }
        };

        NormalizedImage result =
                observed.normalize(encode(new BufferedImage(7000, 3500, BufferedImage.TYPE_BYTE_GRAY), "png"));

        assertThat(decodedLongSide.get()).isBetween(1024, 2047);
        assertThat(result.width()).isEqualTo(512);
        assertThat(result.height()).isEqualTo(256);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void 끝까지_읽을_수_없거나_CMYK_YCCK면_형식_오류다(String kind, byte[] file) {
        assertRejected(file, FORMAT_ERROR);
    }

    static Stream<Arguments> 끝까지_읽을_수_없거나_CMYK_YCCK면_형식_오류다() {
        byte[] jpeg = encode(noise(200, 200), "jpeg");
        byte[] png = encode(noise(200, 200), "png");
        return Stream.of(
                Arguments.of("잘린 JPEG", Arrays.copyOf(jpeg, jpeg.length / 2)),
                Arguments.of("잘린 PNG", Arrays.copyOf(png, png.length / 2)),
                Arguments.of("JPEG 머리만", ascii("\377\330\377\340garbage")),
                Arguments.of("PNG 머리만", Arrays.copyOf(png, 12)),
                Arguments.of("CMYK JPEG", fourChannelJpeg()),
                Arguments.of("YCCK JPEG", withAdobeTransform(fourChannelJpeg(), 2)));
    }

    private static BufferedImage noise(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        return image;
    }

    private static byte[] fourChannelJpeg() {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(output);
            writer.write(
                    new IIOImage(Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, 16, 16, 4, null), null, null));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** SOI 뒤에 Adobe APP14를 끼운다. transform 2가 YCCK다. */
    private static byte[] withAdobeTransform(byte[] jpeg, int transform) {
        byte[] app14 = {(byte) 0xFF, (byte) 0xEE, 0, 14, 'A', 'd', 'o', 'b', 'e', 0, 100, 0, 0, 0, 0, (byte) transform};
        return ByteBuffer.allocate(jpeg.length + app14.length)
                .put(jpeg, 0, 2)
                .put(app14)
                .put(jpeg, 2, jpeg.length - 2)
                .array();
    }

    @Test
    void scan이_50개인_진행형_JPEG는_받는다() {
        NormalizedImage result = codec.normalize(progressiveJpeg(64, 64, 50));

        assertThat(result.width()).isEqualTo(64);
    }

    /** 같은 scan을 반복한 작은 파일은 디코딩 시간을 끝없이 늘린다(ADR D4). */
    @Test
    void scan이_51개면_디코더를_부르지_않고_거절한다() {
        AtomicInteger decodes = new AtomicInteger();
        ImageNormalizer observed = new ImageNormalizer(512, FORMAT_ERROR, DIMENSIONS_ERROR) {
            @Override
            BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
                decodes.incrementAndGet();
                return super.decodePixels(reader, param);
            }
        };

        assertThatThrownBy(() -> observed.normalize(progressiveJpeg(64, 64, 51)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(FORMAT_ERROR));
        assertThat(decodes).hasValue(0);
    }

    /**
     * 디코더는 restart를 기다리다 만난 예약 마커를 버리고 계속 읽는다. 마커 검사가 그 뒤를 길이만큼 건너뛰면 그 안의 scan을
     * 세지 못한다.
     */
    @Test
    void 예약_마커_뒤에_scan을_숨긴_JPEG는_디코더를_부르지_않고_거절한다() {
        AtomicInteger decodes = new AtomicInteger();
        ImageNormalizer observed = new ImageNormalizer(512, FORMAT_ERROR, DIMENSIONS_ERROR) {
            @Override
            BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
                decodes.incrementAndGet();
                return super.decodePixels(reader, param);
            }
        };

        assertThatThrownBy(() -> observed.normalize(jpegHidingScans(0x02, 60)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(FORMAT_ERROR));
        assertThat(decodes).hasValue(0);
    }

    /** 마커 검사가 길이만큼 건너뛰는데 디코더는 안쪽을 읽는 마커가 더 있다. */
    @ParameterizedTest(name = "마커 코드 {0}")
    @ValueSource(
            ints = {0xDE, 0xDF, 0xF0, 0xF1, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xF8, 0xF9, 0xFA, 0xFB, 0xFC, 0xFD})
    void 확장_마커_뒤에_scan을_숨긴_JPEG도_거절한다(int marker) {
        assertRejected(jpegHidingScans(marker, 60), FORMAT_ERROR);
    }

    /** restart 간격 1인 scan 뒤에 이 마커(길이 65535로 읽힌다)를 두고 그 안에 scan을 넣는다. */
    private static byte[] jpegHidingScans(int marker, int hidden) {
        byte[] jpeg = progressiveJpeg(64, 64, 10);
        int lastScan = 0;
        for (int i = 0; i < jpeg.length - 1; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xDA) {
                lastScan = i;
            }
        }
        byte[] scan = Arrays.copyOfRange(jpeg, lastScan, jpeg.length - 2);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(jpeg, 0, jpeg.length - 2);
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDD, 0, 4, 0, 1});
        bytes.writeBytes(scan);
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) marker});
        int skippedFrom = bytes.size();
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xDD, 0, 4, 0, 0});
        for (int i = 0; i < hidden; i++) {
            bytes.writeBytes(scan);
        }
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        bytes.writeBytes(new byte[Math.max(0, skippedFrom + 0xFFFF - bytes.size())]);
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return bytes.toByteArray();
    }

    /** 마커 검사가 디코더와 다르게 읽는 파일이 또 있어도, 디코더가 읽는 scan 수는 상한을 넘지 않는다. */
    @Test
    void 디코더에도_scan_상한을_건다() {
        AtomicInteger lastPass = new AtomicInteger();
        ImageNormalizer observed = new ImageNormalizer(512, FORMAT_ERROR, DIMENSIONS_ERROR) {
            @Override
            BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
                lastPass.set(param.getSourceMaxProgressivePass());
                return super.decodePixels(reader, param);
            }
        };

        observed.normalize(progressiveJpeg(64, 64, 10));

        assertThat(lastPass.get()).isEqualTo(49);
    }

    /** 휴대폰의 모션 포토처럼 EOI 뒤에 붙은 데이터의 바이트는 scan으로 세지 않는다. */
    @Test
    void EOI_뒤의_데이터는_scan으로_세지_않는다() {
        byte[] jpeg = progressiveJpeg(64, 64, 10);
        ByteBuffer withTrailer = ByteBuffer.allocate(jpeg.length + 400).put(jpeg);
        for (int i = 0; i < 200; i++) {
            withTrailer.put((byte) 0xFF).put((byte) 0xDA);
        }

        assertThat(codec.normalize(withTrailer.array()).width()).isEqualTo(64);
    }

    /** 마지막 scan을 반복해 붙여 scan 수를 맞춘다. */
    static byte[] progressiveJpeg(int width, int height, int scans) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            writer.setOutput(output);
            writer.write(null, new IIOImage(filled(width, height, Color.BLUE), null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] jpeg = bytes.toByteArray();
        int written = 0;
        int lastScan = 0;
        for (int i = 0; i < jpeg.length - 1; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xDA) {
                written++;
                lastScan = i;
            }
        }
        assertThat(written).as("인코더가 만든 scan 수").isBetween(2, scans);
        ByteArrayOutputStream padded = new ByteArrayOutputStream();
        padded.write(jpeg, 0, jpeg.length - 2);
        for (int i = written; i < scans; i++) {
            padded.write(jpeg, lastScan, jpeg.length - 2 - lastScan);
        }
        padded.write(jpeg, jpeg.length - 2, 2);
        return padded.toByteArray();
    }

    @ParameterizedTest(name = "방향 {0}, {1}")
    @CsvSource({
        "1, MM", "2, MM", "3, MM", "4, MM", "5, MM", "6, MM", "7, MM", "8, MM",
        "1, II", "2, II", "3, II", "4, II", "5, II", "6, II", "7, II", "8, II",
    })
    void EXIF_방향대로_바로_세운다(int orientation, String byteOrder) {
        BufferedImage upright = quadrants();
        byte[] file = withExif(encode(storedAs(upright, orientation), "jpeg"), orientation, byteOrder);

        NormalizedImage result = codec.normalize(file);

        assertThat(result.width()).isEqualTo(80);
        assertThat(result.height()).isEqualTo(40);
        BufferedImage stored = decode(bytes(result));
        assertColor(stored, 20, 10, Color.RED);
        assertColor(stored, 60, 10, Color.GREEN);
        assertColor(stored, 20, 30, Color.BLUE);
        assertColor(stored, 60, 30, Color.WHITE);
    }

    private static BufferedImage quadrants() {
        BufferedImage image = filled(80, 40, Color.RED);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.GREEN);
        graphics.fillRect(40, 0, 40, 20);
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 20, 40, 20);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(40, 20, 40, 20);
        graphics.dispose();
        return image;
    }

    /** 카메라가 이 방향 값으로 저장했을 픽셀 배열. EXIF 표의 "저장 위치 → 보이는 위치"를 그대로 따른다. */
    private static BufferedImage storedAs(BufferedImage upright, int orientation) {
        boolean swapped = orientation >= 5;
        int width = swapped ? upright.getHeight() : upright.getWidth();
        int height = swapped ? upright.getWidth() : upright.getHeight();
        BufferedImage stored = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int right = width - 1 - x;
                int bottom = height - 1 - y;
                int[] shown = switch (orientation) {
                    case 1 -> new int[] {x, y};
                    case 2 -> new int[] {right, y};
                    case 3 -> new int[] {right, bottom};
                    case 4 -> new int[] {x, bottom};
                    case 5 -> new int[] {y, x};
                    case 6 -> new int[] {bottom, x};
                    case 7 -> new int[] {bottom, right};
                    default -> new int[] {y, right};
                };
                stored.setRGB(x, y, upright.getRGB(shown[0], shown[1]));
            }
        }
        return stored;
    }

    /** SOI 뒤에 방향 태그(0x0112) 하나만 든 APP1 Exif를 끼운다. */
    static byte[] withExif(byte[] jpeg, int orientation, String byteOrder) {
        ByteBuffer app1 = ByteBuffer.allocate(36);
        app1.put((byte) 0xFF).put((byte) 0xE1).putShort((short) 34);
        app1.put(ascii("Exif\0\0")).put(ascii(byteOrder));
        app1.order("II".equals(byteOrder) ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        app1.putShort((short) 42).putInt(8).putShort((short) 1);
        app1.putShort((short) 0x0112).putShort((short) 3).putInt(1);
        app1.putShort((short) orientation).putShort((short) 0).putInt(0);
        return ByteBuffer.allocate(jpeg.length + app1.capacity())
                .put(jpeg, 0, 2)
                .put(app1.array())
                .put(jpeg, 2, jpeg.length - 2)
                .array();
    }

    @Test
    void 저장본에는_EXIF_ICC_코멘트_세그먼트가_없다() {
        byte[] plain = encode(filled(64, 64, Color.BLUE), "jpeg");
        byte[] tagged = withSegment(
                withSegment(withExif(plain, 6, "MM"), 0xE2, ascii("ICC_PROFILE\0\1\1fake")),
                0xFE,
                ascii("secret comment"));

        byte[] stored = bytes(codec.normalize(tagged));

        assertThat(new String(stored, StandardCharsets.ISO_8859_1))
                .doesNotContain("Exif", "ICC_PROFILE", "secret comment");
    }

    /** 회색 이미지를 색 공간 변환으로 그리면 중간 회색이 훨씬 밝아질 수 있다. */
    @ParameterizedTest(name = "{0}")
    @MethodSource
    void 회색_이미지의_밝기를_그대로_둔다(String kind, byte[] file) {
        assertColor(decode(bytes(codec.normalize(file))), 8, 8, new Color(128, 128, 128));
    }

    static Stream<Arguments> 회색_이미지의_밝기를_그대로_둔다() {
        return Stream.of(
                Arguments.of("회색 8비트 JPEG", encode(gray(BufferedImage.TYPE_BYTE_GRAY, 128), "jpeg")),
                Arguments.of("회색 8비트 PNG", encode(gray(BufferedImage.TYPE_BYTE_GRAY, 128), "png")),
                Arguments.of("회색 16비트 PNG", encode(gray(BufferedImage.TYPE_USHORT_GRAY, 128 * 257), "png")),
                Arguments.of("회색+알파 PNG", encode(grayAlpha(128), "png")));
    }

    private static BufferedImage gray(int type, int sample) {
        BufferedImage image = new BufferedImage(16, 16, type);
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                image.getRaster().setSample(x, y, 0, sample);
            }
        }
        return image;
    }

    private static BufferedImage grayAlpha(int sample) {
        ColorModel model = new ComponentColorModel(
                ColorSpace.getInstance(ColorSpace.CS_GRAY),
                true,
                false,
                Transparency.TRANSLUCENT,
                DataBuffer.TYPE_BYTE);
        BufferedImage image = new BufferedImage(model, model.createCompatibleWritableRaster(16, 16), false, null);
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                image.getRaster().setSample(x, y, 0, sample);
                image.getRaster().setSample(x, y, 1, 255);
            }
        }
        return image;
    }

    /** 압축 텍스트는 청크마다 256KiB까지 풀리고 개수 제한이 없다. 풀면 작은 파일이 힙보다 커진다. */
    @Test
    void PNG의_압축_텍스트는_풀지_않는다() {
        int chunks = (int) (Runtime.getRuntime().maxMemory() / (256 * 1024)) + 100;

        NormalizedImage result = codec.normalize(withCompressedText(encode(filled(8, 8, Color.BLUE), "png"), chunks));

        assertThat(result.width()).isEqualTo(8);
    }

    /** IHDR(파일의 33번째 바이트까지) 뒤에 같은 zTXt 청크를 여러 번 넣는다. */
    private static byte[] withCompressedText(byte[] png, int chunks) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.writeBytes(ascii("zTXtComment\0\0"));
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(data)) {
            deflater.write(new byte[256 * 1024 - 1]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] typeAndData = data.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(typeAndData);
        byte[] chunk = ByteBuffer.allocate(typeAndData.length + 8)
                .putInt(typeAndData.length - 4)
                .put(typeAndData)
                .putInt((int) crc.getValue())
                .array();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(png, 0, 33);
        for (int i = 0; i < chunks; i++) {
            bytes.writeBytes(chunk);
        }
        bytes.write(png, 33, png.length - 33);
        return bytes.toByteArray();
    }

    /** 메타데이터를 읽지 않아도 색을 정하는 정보(PNG의 PLTE·tRNS, JPEG의 ICC)는 그대로 쓴다. */
    @Test
    void 팔레트_PNG의_투명색은_흰_배경이_된다() {
        IndexColorModel palette = new IndexColorModel(1, 2, new byte[] {0, 0}, new byte[] {0, 0}, new byte[] {0, 0}, 0);
        BufferedImage allTransparent = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_BINARY, palette);

        assertColor(decode(bytes(codec.normalize(encode(allTransparent, "png")))), 8, 8, Color.WHITE);
    }

    @Test
    void JPEG의_ICC_프로파일대로_색을_읽는다() {
        byte[] profile = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();
        byte[] payload = ByteBuffer.allocate(14 + profile.length)
                .put(ascii("ICC_PROFILE\0\1\1"))
                .put(profile)
                .array();
        byte[] jpeg = withSegment(encode(filled(16, 16, new Color(128, 128, 128)), "jpeg"), 0xE2, payload);

        // 선형 RGB의 128은 sRGB로 188이다
        assertColor(decode(bytes(codec.normalize(jpeg))), 8, 8, new Color(188, 188, 188));
    }

    private static byte[] withSegment(byte[] jpeg, int marker, byte[] payload) {
        return ByteBuffer.allocate(jpeg.length + 4 + payload.length)
                .put(jpeg, 0, 2)
                .put((byte) 0xFF)
                .put((byte) marker)
                .putShort((short) (payload.length + 2))
                .put(payload)
                .put(jpeg, 2, jpeg.length - 2)
                .array();
    }

    static byte[] jpegClaiming(int width, int height) {
        byte[] jpeg = encode(filled(8, 8, Color.BLUE), "jpeg");
        int sof = indexOfMarker(jpeg, 0xC0);
        ByteBuffer.wrap(jpeg).putShort(sof + 5, (short) height).putShort(sof + 7, (short) width);
        return jpeg;
    }

    /** IHDR의 가로·세로는 파일 16번째 바이트부터다. */
    private static byte[] pngClaiming(int width, int height) {
        byte[] png = encode(filled(8, 8, Color.BLUE), "png");
        ByteBuffer.wrap(png).putInt(16, width).putInt(20, height);
        return png;
    }

    static int indexOfMarker(byte[] jpeg, int code) {
        for (int i = 0; i < jpeg.length - 1; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == code) {
                return i;
            }
        }
        throw new IllegalStateException("마커가 없다: " + code);
    }

    /** 저장될 JPEG 바이트. 공개 API가 배열을 주지 않으므로 스트림으로 읽는다. */
    static byte[] bytes(NormalizedImage image) {
        try (InputStream in = image.openStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static BufferedImage filled(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        return image;
    }

    public static byte[] encode(BufferedImage image, String format) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            assertThat(ImageIO.write(image, format, bytes))
                    .as("%s writer", format)
                    .isTrue();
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
