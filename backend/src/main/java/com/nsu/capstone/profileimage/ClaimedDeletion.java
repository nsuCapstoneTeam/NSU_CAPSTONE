package com.nsu.capstone.profileimage;

/**
 * 정리 작업이 빌린 대기열 행.
 *
 * @param deletedBefore 이미 한 번 지웠다. 이번에 지우면 대기열에서 뺀다
 * @param attempts 이번을 포함해 빌린 횟수
 */
record ClaimedDeletion(String objectKey, boolean deletedBefore, int attempts) {}
