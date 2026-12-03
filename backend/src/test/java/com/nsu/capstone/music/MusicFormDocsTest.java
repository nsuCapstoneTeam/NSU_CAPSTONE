package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.web.multipart.MultipartFile;

/** OpenAPI 문서의 파트 이름이 서버가 읽는 이름과 같은지 대조한다(ADR music_upload/04 §2). 모르는 이름이 있거나 읽는 이름이 빠지면 해석이 실패한다. */
class MusicFormDocsTest {

    @Test
    void 업로드_문서의_파트만으로_업로드_폼을_해석한다() {
        List<FormPart> parts = parts(
                MusicFormDocs.Upload.class,
                Map.of(
                        "title", "곡",
                        "isCover", "false",
                        "isOwnComposition", "true",
                        // 이용허락서 파트가 문서에서 빠지면 RIGHTS_LICENSE_REQUIRED로 실패하게 한다
                        "hasThirdPartyRights", "true",
                        "isCollectivelyManaged", "false",
                        "isRightsWarranted", "true",
                        "rightsWarrantyVersion", "v1"));

        assertThatCode(() -> UploadForm.parse(parts, new UploadForm.Rules("v1", 5, true)))
                .doesNotThrowAnyException();
    }

    @Test
    void 등록_문서의_파트만으로_등록_폼을_해석한다() {
        List<FormPart> parts =
                parts(MusicFormDocs.CopyrightRegistration.class, Map.of("registrationNumber", "C-2026-000001"));

        assertThatCode(() -> RegistrationForm.parse(parts)).doesNotThrowAnyException();
    }

    private static List<FormPart> parts(Class<? extends Record> form, Map<String, String> texts) {
        List<FormPart> parts = new ArrayList<>();
        for (RecordComponent component : form.getRecordComponents()) {
            Class<?> type = component.getType();
            if (type == MultipartFile.class || type == List.class) {
                IncomingFile content = new IncomingFile(1, new ByteArrayResource(new byte[1]));
                parts.add(new FormPart.Attachment(component.getName(), content));
            } else {
                parts.add(new FormPart.Text(component.getName(), texts.get(component.getName())));
            }
        }
        return parts;
    }
}
