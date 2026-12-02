package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.List;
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
        FormFields fields = FormFields.collect(parts, TEXT_NAMES, Set.of(FILE, LICENSE_FILES));
        IncomingFile file = fields.file(FILE);
        List<IncomingFile> licenses = fields.files(LICENSE_FILES);
        RightsDeclaration rights = new RightsDeclaration(
                flag(fields, "isCover"),
                flag(fields, "isOwnComposition"),
                flag(fields, "hasThirdPartyRights"),
                flag(fields, "isCollectivelyManaged"),
                fields.text("rightsWarrantyVersion"));
        if (!flag(fields, "isRightsWarranted")) {
            throw FormFields.invalid();
        }
        if ((!rights.hasThirdPartyRights() && !licenses.isEmpty()) || licenses.size() > rules.maxLicenseFiles()) {
            throw FormFields.invalid();
        }
        MusicTitle title = MusicTitle.of(fields.text("title"));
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
        return new UploadForm(file, title, rights, licenses);
    }

    private static boolean flag(FormFields fields, String name) {
        return switch (fields.text(name)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw FormFields.invalid();
        };
    }

    /** 설정에서 오는 검사 기준 */
    record Rules(String warrantyVersion, int maxLicenseFiles, boolean rejectsCollectivelyManaged) {}
}
