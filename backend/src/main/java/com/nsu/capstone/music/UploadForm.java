package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 곡 업로드의 파트를 값으로 바꾼 것(04 §2.1) */
record UploadForm(IncomingFile file, MusicTitle title, RightsDeclaration rights, List<IncomingFile> licenseFiles) {

    private static final String FILE = "file";
    private static final String LICENSE_FILES = "licenseFiles";
    private static final Set<String> TEXT_NAMES = Set.of(
            "title",
            "isCover",
            "isOwnComposition",
            "hasThirdPartyRights",
            "isCollectivelyManaged",
            "isRightsWarranted",
            "rightsWarrantyVersion");

    static UploadForm parse(List<FormPart> parts, Rules rules) {
        Map<String, String> texts = new HashMap<>();
        IncomingFile file = null;
        List<IncomingFile> licenses = new ArrayList<>();
        for (FormPart part : parts) {
            switch (part) {
                case FormPart.Text text -> {
                    if (!TEXT_NAMES.contains(text.name()) || texts.putIfAbsent(text.name(), text.value()) != null) {
                        throw invalid();
                    }
                }
                case FormPart.Attachment attachment -> {
                    if (attachment.name().equals(FILE) && file == null) {
                        file = attachment.content();
                    } else if (attachment.name().equals(LICENSE_FILES)) {
                        licenses.add(attachment.content());
                    } else {
                        throw invalid();
                    }
                }
            }
        }
        if (file == null) {
            throw invalid();
        }
        RightsDeclaration rights = new RightsDeclaration(
                flag(texts, "isCover"),
                flag(texts, "isOwnComposition"),
                flag(texts, "hasThirdPartyRights"),
                flag(texts, "isCollectivelyManaged"),
                required(texts, "rightsWarrantyVersion"));
        if (!flag(texts, "isRightsWarranted")) {
            throw invalid();
        }
        if ((!rights.hasThirdPartyRights() && !licenses.isEmpty()) || licenses.size() > rules.maxLicenseFiles()) {
            throw invalid();
        }
        MusicTitle title = MusicTitle.of(texts.get("title"));
        if (!rights.rightsWarrantyVersion().equals(rules.warrantyVersion())) {
            throw new BusinessException(ErrorCode.REQUIRED_TERMS_NOT_AGREED);
        }
        if (rights.isCover()) {
            throw new BusinessException(ErrorCode.COVER_MUSIC_NOT_ACCEPTED);
        }
        if (!rights.isOwnComposition()) {
            throw new BusinessException(ErrorCode.THIRD_PARTY_COMPOSITION_NOT_ACCEPTED);
        }
        if (rights.isCollectivelyManaged() && rules.rejectsCollectivelyManaged()) {
            throw new BusinessException(ErrorCode.COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED);
        }
        if (rights.hasThirdPartyRights() && licenses.isEmpty()) {
            throw new BusinessException(ErrorCode.RIGHTS_LICENSE_REQUIRED);
        }
        return new UploadForm(file, title, rights, List.copyOf(licenses));
    }

    private static boolean flag(Map<String, String> texts, String name) {
        return switch (required(texts, name)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw invalid();
        };
    }

    private static String required(Map<String, String> texts, String name) {
        String value = texts.get(name);
        if (value == null) {
            throw invalid();
        }
        return value;
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    /** 설정에서 오는 검사 기준 */
    record Rules(String warrantyVersion, int maxLicenseFiles, boolean rejectsCollectivelyManaged) {}
}
