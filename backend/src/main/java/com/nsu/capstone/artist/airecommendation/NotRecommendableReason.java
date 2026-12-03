package com.nsu.capstone.artist.airecommendation;

/** 추천에 참여하지 못하는 이유(API 13 §3). 선언 순서가 화면 안내 순서다. */
enum NotRecommendableReason {
    NOT_TURNED_ON,
    ACCOUNT_NOT_ACTIVE,
    NO_RECOMMENDABLE_MUSIC
}
