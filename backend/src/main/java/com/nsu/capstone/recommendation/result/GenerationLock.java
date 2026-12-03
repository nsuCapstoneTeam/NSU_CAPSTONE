package com.nsu.capstone.recommendation.result;

/** 잡은 잠금 하나. 요청 스레드 하나만 쓴다. */
final class GenerationLock implements AutoCloseable {

    @Override
    public void close() {}
}
