package com.nsu.capstone.global.aiserver;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("ai-server")
record AiServerProperties(@DefaultValue("") String serviceToken) {}
