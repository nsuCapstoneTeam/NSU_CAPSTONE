package com.nsu.capstone.artist.airecommendation;

/**
 * 켜기 본문(API 13 §2).
 *
 * @param consentVersion 화면에 보여 준 AI 분석 동의 문구의 버전
 * @param revision 화면이 마지막으로 받은 상태의 revision
 */
record AiRecommendationRequest(String consentVersion, Long revision) {}
