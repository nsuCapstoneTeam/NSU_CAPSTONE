package com.nsu.capstone.music;

import java.util.List;
import java.util.UUID;

/** 내 곡 목록 응답(04 §1.2). */
record MusicListView(List<MusicView> items, List<DeletedSong> deletedItems) {

    record DeletedSong(UUID musicId, String title, DeletedReason deletedReason, String deletedAt) {}

    /** 목록에 보이는 삭제 사유. {@code music.deleted_reason}의 값이다. */
    enum DeletedReason {
        AI_INPUT_REJECTED
    }
}
