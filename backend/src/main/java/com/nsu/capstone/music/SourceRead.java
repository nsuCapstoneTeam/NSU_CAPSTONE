package com.nsu.capstone.music;

/** 원본 읽기 결과. S3 예외의 분류는 저장소 구현 안에 둔다(ADR music_upload/06 §3·§8). {@code label}은 로그에 남겨도 되는 값이다. */
sealed interface SourceRead {

    record Bytes(byte[] content) implements SourceRead {}

    /** 기록된 크기보다 많이 와서 읽기를 멈췄다 */
    record Oversized() implements SourceRead {}

    /** 키가 없거나 읽을 권한이 없다 */
    record Unavailable(String label) implements SourceRead {}

    record TimedOut() implements SourceRead {}

    record Failed(String label) implements SourceRead {}
}
