package com.nsu.capstone.music;

import java.util.UUID;

/** 같은 파일로 이미 올린, 삭제하지 않은 곡 */
record ExistingUpload(UUID musicId, UploadFingerprint fingerprint) {}
