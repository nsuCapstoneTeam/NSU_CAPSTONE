package com.nsu.capstone.music;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;

/**
 * OpenAPI 문서에만 쓰는 곡 multipart 본문의 모양(ADR music_upload/04 §2). 서버는 이 타입으로 읽지 않는다. 파트 이름은 {@link UploadForm}과 {@link
 * RegistrationForm}이 읽는 이름과 같아야 한다.
 */
interface MusicFormDocs {

    @Schema(name = "MusicUploadForm")
    record Upload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            MultipartFile file,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String title,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean isCover,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean isOwnComposition,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean hasThirdPartyRights,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean isCollectivelyManaged,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Boolean isRightsWarranted,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String rightsWarrantyVersion,

            List<MultipartFile> licenseFiles) {}

    @Schema(name = "CopyrightRegistrationForm")
    record CopyrightRegistration(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String registrationNumber,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            MultipartFile certificate) {}
}
