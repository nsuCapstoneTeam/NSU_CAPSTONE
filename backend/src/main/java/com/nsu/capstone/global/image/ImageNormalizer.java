package com.nsu.capstone.global.image;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.color.ColorSpace;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.SampleModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MimeTypes;

/** 신뢰하지 않는 JPEG·PNG를 다시 그린다. 형식은 앞 바이트로만 가른다(ADR profile_image/00 D3·D4, event_stage_plan/00 D4·D5). */
@Slf4j
@RequiredArgsConstructor
public class ImageNormalizer {

    private static final Set<String> SUPPORTED_TYPES = Set.of("image/jpeg", "image/png");
    private static final int MAX_INPUT_SIDE = 8192;
    private static final long MAX_INPUT_PIXELS = 50_000_000;
    /** 일반 진행형 JPEG는 scan이 10개 안팎이다. 설정값이 아니다(ADR D4). */
    private static final int MAX_SCANS = 50;

    private static final float QUALITY = 0.85f;
    /** 펼친 픽셀 버퍼의 상한. 넘으면 건너뛰는 간격을 늘린다 */
    static final long PIXEL_BUFFER_BUDGET = 48L * 1024 * 1024;

    private final int maxOutputSide;
    private final ErrorCode formatError;
    private final ErrorCode dimensionsError;

    /** @throws BusinessException formatError·dimensionsError. JVM 오류는 IllegalStateException(500) */
    public NormalizedImage normalize(byte[] source) {
        try {
            boolean isJpeg = "image/jpeg".equals(requireSupportedFormat(source));
            JpegStructure jpeg = isJpeg ? JpegStructure.of(source) : null;
            BufferedImage image = keepGrayBrightness(read(source, jpeg));
            double scale = Math.min(1.0, (double) maxOutputSide / Math.max(image.getWidth(), image.getHeight()));
            BufferedImage resized =
                    resize(image, Math.max(1, (int) Math.round(image.getWidth() * scale)), Math.max(1, (int)
                            Math.round(image.getHeight() * scale)));
            BufferedImage upright = jpeg == null ? resized : turnUpright(resized, jpeg.orientation());
            return new NormalizedImage(writeJpeg(upright), upright.getWidth(), upright.getHeight());
        } catch (IOException e) {
            throw new UncheckedIOException("이미지를 처리하지 못했다", e);
        }
    }

    /**
     * 픽셀을 건너뛰는 간격. 출력의 두 배 안팎만 펼치는 간격에서 시작해, 펼친 픽셀 버퍼가 {@link #PIXEL_BUFFER_BUDGET} 이하가 될
     * 때까지 늘린다(ADR event_stage_plan/00 D4).
     */
    static int subsamplingStep(int width, int height, int bytesPerPixel, int maxOutputSide) {
        int step = Math.max(1, Math.max(width, height) / (maxOutputSide * 2));
        while ((long) Math.ceilDiv(width, step) * Math.ceilDiv(height, step) * bytesPerPixel > PIXEL_BUFFER_BUDGET) {
            step++;
        }
        return step;
    }

    /** 파일 앞 바이트로만 판별한다. 파일 이름과 Content-Type은 받지 않는다. */
    private String requireSupportedFormat(byte[] source) throws IOException {
        String type = MimeTypes.getDefaultMimeTypes()
                .detect(new ByteArrayInputStream(source), new Metadata())
                .toString();
        if (!SUPPORTED_TYPES.contains(type)) {
            throw new BusinessException(formatError);
        }
        return type;
    }

    /** @param jpeg JPEG가 아니면 null */
    private BufferedImage read(byte[] source, JpegStructure jpeg) {
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(source))) {
            ImageReader reader = ImageIO.getImageReaders(input).next();
            try {
                // 메타데이터를 읽으면 PNG의 압축 텍스트가 개수 제한 없이 힙에 풀린다. 색 정보(PLTE·tRNS·ICC)는 그래도 읽는다
                reader.setInput(input, false, true);
                // 머리말만 읽는다. 큰 이미지는 픽셀을 펼치기 전에 거절한다
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                requireDimensionsInRange(width, height);
                if (jpeg != null) {
                    requireReadableJpeg(jpeg);
                }
                ImageReadParam param = reader.getDefaultReadParam();
                // 출력은 512px이라 그 두 배 안팎만 펼치면 된다. 힙 사용이 입력 크기를 따라가지 않는다
                int step = subsamplingStep(width, height, bytesPerPixel(reader), maxOutputSide);
                param.setSourceSubsampling(step, step, 0, 0);
                if (jpeg != null) {
                    // 마커 검사가 놓친 scan이 있어도 디코딩 시간은 상한 안에 남는다
                    param.setSourceProgressivePasses(0, MAX_SCANS);
                }
                return decodePixels(reader, param);
            } finally {
                reader.dispose();
            }
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // 깨진 파일에서 ImageIO는 IOException 말고도 여러 실행 예외를 던진다
            failIfServerError(e);
            log.warn("이미지를 읽지 못했다: {}", e.getClass().getName());
            throw new BusinessException(formatError);
        }
    }

    /**
     * JDK가 감싼 Error(예: OutOfMemoryError)는 파일이 아니라 서버 문제라 400이 아니라 서버 오류(500)로 넘긴다. 예외 메시지는 파일 내용을 담을
     * 수 있어 로그에는 종류만 남긴다.
     */
    private static void failIfServerError(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof Error) {
                log.error("이미지를 읽다가 JVM 오류가 났다: {}", cause.getClass().getName());
                throw new IllegalStateException("이미지를 읽다가 JVM 오류가 났다", failure);
            }
        }
    }

    private void requireReadableJpeg(JpegStructure jpeg) {
        if (jpeg.scans() > MAX_SCANS || !jpeg.complete() || jpeg.components() == 4) {
            throw new BusinessException(formatError);
        }
    }

    /**
     * 디코더가 실제로 만들 이미지의 픽셀 하나가 차지하는 바이트. 머리말의 원본 형식이 아니라 기본 출력 타입에서 읽는다. 4보다 작으면 4로
     * 센다. 회색+투명은 밝기를 지키려고 4바이트 사본을 하나 더 만들므로 그만큼 더한다.
     */
    private static int bytesPerPixel(ImageReader reader) throws IOException {
        ImageTypeSpecifier type = reader.getImageTypes(0).next();
        SampleModel samples = type.getSampleModel();
        int bytes = Math.max(4, samples.getNumDataElements() * DataBuffer.getDataTypeSize(samples.getDataType()) / 8);
        ColorModel colors = type.getColorModel();
        boolean grayWithAlpha = colors.getColorSpace().getType() == ColorSpace.TYPE_GRAY && colors.hasAlpha();
        return grayWithAlpha ? bytes + 4 : bytes;
    }

    /** 픽셀을 펼치는 유일한 곳. 테스트가 호출 횟수와 펼친 크기를 본다. */
    BufferedImage decodePixels(ImageReader reader, ImageReadParam param) throws IOException {
        return reader.read(0, param);
    }

    private void requireDimensionsInRange(int width, int height) {
        if (Math.max(width, height) > MAX_INPUT_SIDE || (long) width * height > MAX_INPUT_PIXELS) {
            throw new BusinessException(dimensionsError);
        }
    }

    /**
     * 회색+알파 이미지는 Java2D가 선형 회색으로 보고 변환해 중간 회색이 크게 밝아진다. 저장된 값을 그대로 sRGB 세 채널에
     * 옮긴다.
     */
    private static BufferedImage keepGrayBrightness(BufferedImage image) {
        ColorModel model = image.getColorModel();
        if (model.getColorSpace().getType() != ColorSpace.TYPE_GRAY || !model.hasAlpha()) {
            return image;
        }
        Raster raster = image.getRaster();
        int shift = model.getComponentSize(0) - 8;
        BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                int gray = raster.getSample(x, y, 0) >> shift;
                int alpha = raster.getSample(x, y, 1) >> shift;
                copy.setRGB(x, y, alpha << 24 | gray << 16 | gray << 8 | gray);
            }
        }
        return copy;
    }

    /** 한 번에 크게 줄이면 계단 현상이 생기므로 절반씩 줄인다. */
    private static BufferedImage resize(BufferedImage image, int width, int height) {
        BufferedImage current = image;
        do {
            int nextWidth = Math.max(width, current.getWidth() / 2);
            int nextHeight = Math.max(height, current.getHeight() / 2);
            BufferedImage next = new BufferedImage(nextWidth, nextHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = next.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            // JPEG는 투명을 담지 못한다. 흰 배경에 합친다
            graphics.drawImage(current, 0, 0, nextWidth, nextHeight, Color.WHITE, null);
            graphics.dispose();
            current = next;
        } while (current.getWidth() != width || current.getHeight() != height);
        return current;
    }

    /** EXIF 방향 값대로 돌리거나 뒤집는다. 5~8은 가로와 세로가 바뀐다. */
    private static BufferedImage turnUpright(BufferedImage image, int orientation) {
        int width = image.getWidth();
        int height = image.getHeight();
        AffineTransform transform = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, height, width);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, width);
            default -> null;
        };
        if (transform == null) {
            return image;
        }
        boolean swapped = orientation >= 5;
        BufferedImage turned =
                new BufferedImage(swapped ? height : width, swapped ? width : height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = turned.createGraphics();
        graphics.drawImage(image, transform, null);
        graphics.dispose();
        return turned;
    }

    private static byte[] writeJpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream output = new MemoryCacheImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
