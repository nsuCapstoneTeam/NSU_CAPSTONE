package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class UploadFormTest {

    private static final UploadForm.Rules RULES = new UploadForm.Rules("v1", 5, true);

    private final IncomingFile audio = MusicFixtures.file(new byte[] {1});

    private final IncomingFile license = MusicFixtures.file(new byte[] {2});

    @Test
    void 파트를_읽어_앞뒤_공백을_지운_제목과_신고와_파일로_바꾼다() {
        Map<String, String> texts = texts();
        texts.put("title", "  봄비  ");
        texts.put("hasThirdPartyRights", "true");

        UploadForm form = UploadForm.parse(parts(texts, license), RULES);

        assertThat(form)
                .isEqualTo(new UploadForm(
                        audio,
                        new MusicTitle("봄비"),
                        new RightsDeclaration(false, true, true, false, "v1"),
                        List.of(license)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "file",
                "title",
                "isCover",
                "isOwnComposition",
                "hasThirdPartyRights",
                "isCollectivelyManaged",
                "isRightsWarranted",
                "rightsWarrantyVersion"
            })
    void 필수_파트가_빠지면_VALIDATION_ERROR다(String name) {
        List<FormPart> parts = parts(texts()).stream()
                .filter(part -> !part.name().equals(name))
                .toList();

        assertRejected(parts, ErrorCode.VALIDATION_ERROR);
    }

    @ParameterizedTest
    @CsvSource({
        "isCover, yes",
        "isOwnComposition, TRUE",
        "hasThirdPartyRights, 1",
        "isCollectivelyManaged, ''",
        "isRightsWarranted, True"
    })
    void 불리언_파트는_true와_false만_받는다(String name, String value) {
        Map<String, String> texts = texts();
        texts.put(name, value);

        assertRejected(parts(texts), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void 권리_확인_동의를_하지_않으면_VALIDATION_ERROR다() {
        Map<String, String> texts = texts();
        texts.put("isRightsWarranted", "false");

        assertRejected(parts(texts), ErrorCode.VALIDATION_ERROR);
    }

    static Stream<FormPart> 계약과_다른_파트() {
        IncomingFile extra = MusicFixtures.file(new byte[] {3});
        return Stream.of(
                new FormPart.Attachment("title", extra),
                new FormPart.Text("file", "audio"),
                new FormPart.Text("licenseFiles", "license"),
                new FormPart.Text("title", "여름비"),
                new FormPart.Attachment("file", extra),
                new FormPart.Text("memo", "x"),
                new FormPart.Attachment("cover", extra));
    }

    @ParameterizedTest
    @MethodSource("계약과_다른_파트")
    void 종류가_틀리거나_두_번_왔거나_계약에_없는_파트는_VALIDATION_ERROR다(FormPart extra) {
        List<FormPart> parts = parts(texts());
        parts.add(extra);

        assertRejected(parts, ErrorCode.VALIDATION_ERROR);
    }

    private static void assertRejected(List<FormPart> parts, ErrorCode error) {
        assertThatThrownBy(() -> UploadForm.parse(parts, RULES))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(error));
    }

    /** 곡을 올릴 수 있는 텍스트 파트 */
    private static Map<String, String> texts() {
        Map<String, String> texts = new LinkedHashMap<>();
        texts.put("title", "봄비");
        texts.put("isCover", "false");
        texts.put("isOwnComposition", "true");
        texts.put("hasThirdPartyRights", "false");
        texts.put("isCollectivelyManaged", "false");
        texts.put("isRightsWarranted", "true");
        texts.put("rightsWarrantyVersion", "v1");
        return texts;
    }

    private List<FormPart> parts(Map<String, String> texts, IncomingFile... licenses) {
        List<FormPart> parts = new ArrayList<>();
        parts.add(new FormPart.Attachment("file", audio));
        texts.forEach((name, value) -> parts.add(new FormPart.Text(name, value)));
        for (IncomingFile file : licenses) {
            parts.add(new FormPart.Attachment("licenseFiles", file));
        }
        return parts;
    }
}
