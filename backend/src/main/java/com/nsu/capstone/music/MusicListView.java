package com.nsu.capstone.music;

import java.util.List;

/** 내 곡 목록 응답(04 §1.2). */
record MusicListView(List<MusicView> items, List<DeletedSong> deletedItems) {

    record DeletedSong() {}
}
