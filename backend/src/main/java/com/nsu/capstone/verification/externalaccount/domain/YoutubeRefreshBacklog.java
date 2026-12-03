package com.nsu.capstone.verification.externalaccount.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * ID 확인 작업의 실패 감시가 한 번에 읽는 YouTube 채널·영상 행의 상태. 행이 하나도 없으면 가장 오래된 확인 시각은 없고 대상 행 수는 0이다.
 *
 * @param oldestRefreshedAt 확인한 지 가장 오래된 행의 확인 시각
 * @param dueRows 기준 시각보다 오래돼 다시 확인할 행의 수
 */
public record YoutubeRefreshBacklog(Optional<Instant> oldestRefreshedAt, int dueRows) {}
