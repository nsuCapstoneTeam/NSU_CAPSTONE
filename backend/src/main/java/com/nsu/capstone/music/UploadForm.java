package com.nsu.capstone.music;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 곡 업로드의 파트를 값으로 바꾼 것(04 §2.1) */
record UploadForm(IncomingFile file, MusicTitle title, RightsDeclaration rights, List<IncomingFile> licenseFiles) {

    private static final String FILE = "file";
    private static final String LICENSE_FILES = "licenseFiles";

    static UploadForm parse(List<FormPart> parts, Rules rules) {
        Map<String, String> texts = new HashMap<>();
        IncomingFile file = null;
        List<IncomingFile> licenses = new ArrayList<>();
        for (FormPart part : parts) {
            switch (part) {
                case FormPart.Text text -> texts.put(text.name(), text.value());
                case FormPart.Attachment attachment -> {
                    if (attachment.name().equals(FILE)) {
                        file = attachment.content();
                    } else if (attachment.name().equals(LICENSE_FILES)) {
                        licenses.add(attachment.content());
                    }
                }
            }
        }
        RightsDeclaration rights = new RightsDeclaration(
                Boolean.parseBoolean(texts.get("isCover")),
                Boolean.parseBoolean(texts.get("isOwnComposition")),
                Boolean.parseBoolean(texts.get("hasThirdPartyRights")),
                Boolean.parseBoolean(texts.get("isCollectivelyManaged")),
                texts.get("rightsWarrantyVersion"));
        return new UploadForm(file, MusicTitle.of(texts.get("title")), rights, List.copyOf(licenses));
    }

    /** 설정에서 오는 검사 기준 */
    record Rules(String warrantyVersion, int maxLicenseFiles, boolean rejectsCollectivelyManaged) {}
}
