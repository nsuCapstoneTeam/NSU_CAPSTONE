package com.nsu.capstone.profileimage;

/** 저장할 JPEG와 그 크기. */
record NormalizedImage(byte[] jpeg, int width, int height) {}
