package com.nsu.capstone.music;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 삭제한 곡의 파일 정리 작업 설정({@code config/music.properties}, ADR music_upload/09 §5) */
@ConfigurationProperties("music.deleted-file-sweep")
record DeletedMusicFileSweepProperties(Duration interval, int batchSize) {}
