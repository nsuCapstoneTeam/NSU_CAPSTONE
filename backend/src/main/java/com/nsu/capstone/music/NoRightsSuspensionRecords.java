package com.nsu.capstone.music;

import java.util.UUID;

/** 중단 절차(NSU-104)가 생기기 전에는 기록이 없다. */
class NoRightsSuspensionRecords implements RightsSuspensionRecords {

    @Override
    public boolean isRecorded(UUID artistId, Sha256 sha256) {
        return false;
    }
}
