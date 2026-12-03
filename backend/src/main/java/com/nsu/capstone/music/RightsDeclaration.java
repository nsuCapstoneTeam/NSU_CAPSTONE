package com.nsu.capstone.music;

/** 아티스트가 올릴 때 신고한 권리 관계와 동의한 문구 버전(04 §2.1) */
record RightsDeclaration(
        boolean isCover,
        boolean isOwnComposition,
        boolean hasThirdPartyRights,
        boolean isCollectivelyManaged,
        String rightsWarrantyVersion) {}
