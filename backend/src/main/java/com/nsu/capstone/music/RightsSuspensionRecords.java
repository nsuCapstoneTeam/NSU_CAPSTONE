package com.nsu.capstone.music;

import java.util.UUID;

/** 권리 문제로 중단한 곡의 기록. 중단된 곡과 같은 파일은 다시 받지 않는다(04 §2.3). */
interface RightsSuspensionRecords {

    boolean isRecorded(UUID artistId, Sha256 sha256);
}
