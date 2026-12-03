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

    @Test
    void 제3자_권리가_없다고_하고_이용허락서를_보내면_VALIDATION_ERROR다() {
        assertRejected(parts(texts(), license), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void 이용허락서는_설정한_개수까지만_받는다() {
        Map<String, String> texts = texts();
        texts.put("hasThirdPartyRights", "true");
        IncomingFile[] five = {license, license, license, license, license};

        assertThat(UploadForm.parse(parts(texts, five), RULES).licenseFiles()).hasSize(5);
        assertRejected(parts(texts, license, license, license, license, license, license), ErrorCode.VALIDATION_ERROR);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 101})
    void 제목이_1자에서_100자가_아니면_VALIDATION_ERROR다(int length) {
        Map<String, String> texts = texts();
        texts.put("title", "가".repeat(length));

        assertRejected(parts(texts), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void 지금_버전이_아닌_동의_문구는_다른_신고보다_먼저_거절한다() {
        Map<String, String> texts = texts();
        texts.put("rightsWarrantyVersion", "v2");
        texts.put("isCover", "true");

        assertRejected(parts(texts), ErrorCode.REQUIRED_TERMS_NOT_AGREED);
    }

    @Test
    void 커버곡은_남의_작곡과_신탁보다_먼저_거절한다() {
        Map<String, String> texts = texts();
        texts.put("isCover", "true");
        texts.put("isOwnComposition", "false");
        texts.put("isCollectivelyManaged", "true");

        assertRejected(parts(texts), ErrorCode.COVER_MUSIC_NOT_ACCEPTED);
    }

    @Test
    void 직접_작사_작곡_편곡하고_권리를_가진_곡이_아니면_신탁보다_먼저_거절한다() {
        Map<String, String> texts = texts();
        texts.put("isOwnComposition", "false");
        texts.put("isCollectivelyManaged", "true");

        assertRejected(parts(texts), ErrorCode.THIRD_PARTY_COMPOSITION_NOT_ACCEPTED);
    }

    @Test
    void 신탁곡은_이용허락서_누락보다_먼저_거절한다() {
        Map<String, String> texts = texts();
        texts.put("isCollectivelyManaged", "true");
        texts.put("hasThirdPartyRights", "true");

        assertRejected(parts(texts), ErrorCode.COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED);
    }

    @Test
    void 신탁곡_검사를_끈_설정에서는_신탁곡을_받는다() {
        Map<String, String> texts = texts();
        texts.put("isCollectivelyManaged", "true");

        UploadForm form = UploadForm.parse(parts(texts), new UploadForm.Rules("v1", 5, false));

        assertThat(form.rights().isCollectivelyManaged()).isTrue();
    }

    @Test
    void 제3자_권리가_있는데_이용허락서가_없으면_거절한다() {
        Map<String, String> texts = texts();
        texts.put("hasThirdPartyRights", "true");

        assertRejected(parts(texts), ErrorCode.RIGHTS_LICENSE_REQUIRED);
    }

    private static void assertRejected(List<FormPart> parts, ErrorCode error) {
        assertThatThrownBy(() -> UploadForm.parse(parts, RULES))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(error));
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
