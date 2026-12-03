package com.nsu.capstone.music;

import java.util.List;

/** 비공개 저장소. 읽는 메서드는 두지 않는다(ADR music_upload/04 §3). */
interface PrivateObjectStore {

    /** 새 객체만 만든다. 같은 키의 객체가 이미 있으면 덮어쓰지 않고 false다. */
    boolean put(ObjectKey key, IncomingFile content, String contentType);

    /**
     * 키가 몇 개든 저장소 호출은 한 번이다. 없는 키를 지워도 성공이다. 저장소가 키 일부를 지우지 못했다고 답하면 그 키마다 WARN을 남기고,
     * 호출 자체가 실패하면 예외를 던진다(ADR music_upload/04 §6).
     */
    void delete(List<ObjectKey> keys);

    /** 지운 객체의 내용이 남지 않는 저장소인지 확인한다. 아니면 IllegalStateException이다(ADR music_upload/04 §6). */
    void requirePermanentDeletes();
}
