package com.nsu.capstone.global.image;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 서버마다 두는 디코딩 자리 설정(ADR event_stage_plan/00 D5). 프로필 이미지와 무대 도면이 함께 쓴다. */
@ConfigurationProperties("image-decode")
record ImageDecodeProperties(int slots, Duration slotWait) {}
