package com.nsu.capstone.music;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** AI 음원 등록 설정({@code config/music-ai-registration.properties}, ADR music_upload/06 §15) */
@ConfigurationProperties("music.ai-registration")
record AiRegistrationProperties(Duration sourceReadTimeout) {}
