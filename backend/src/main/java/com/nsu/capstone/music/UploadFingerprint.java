package com.nsu.capstone.music;

import java.util.Comparator;
import java.util.List;

/** 같은 파일을 다시 올렸을 때 같은 요청인지 비교하는 입력(04 §2.3). 이용허락서는 보낸 순서와 상관없이 비교한다. */
record UploadFingerprint(MusicTitle title, RightsDeclaration rights, List<Sha256> licenseHashes) {

    UploadFingerprint {
        licenseHashes = licenseHashes.stream()
                .sorted(Comparator.comparing(Sha256::hex))
                .toList();
    }
}
