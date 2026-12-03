package com.nsu.capstone.music;

/** 등록번호 조회 결과 */
sealed interface RegistryLookup {

    record Found(RegistryRecord record, RegistrySource source) implements RegistryLookup {}

    /** 등록부에 그 번호가 없다. */
    record NotFound() implements RegistryLookup {}

    /** 등록부를 조회할 수 없다. */
    record Unavailable() implements RegistryLookup {}
}
