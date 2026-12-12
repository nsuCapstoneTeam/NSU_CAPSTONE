package com.nsu.capstone.global.image;

/** 저장할 JPEG와 그 크기. */
public record NormalizedImage(byte[] jpeg, int width, int height) {}
