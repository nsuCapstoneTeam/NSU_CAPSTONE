package com.nsu.capstone.music;

import java.util.List;
import java.util.Set;

/** 비공개 저장소. 읽기는 AI 등록이 원본을 가져올 때만 쓴다(ADR music_upload/06 §3). */
interface PrivateObjectStore {

    /** 새 객체만 만든다. 같은 키의 객체가 이미 있으면 덮어쓰지 않고 false다. */
    boolean put(ObjectKey key, IncomingFile content, String contentType);

    /** {@code expectedSize}보다 많이 오면 거기서 멈춘다. S3 실패는 예외가 아니라 결과로 돌려준다. */
    SourceRead read(ObjectKey key, long expectedSize);

    /**
     * 키가 몇 개든 한 번 부른다. 없는 키를 지워도 성공이다. 저장소가 지우지 못했다고 답한 키와 실패한 요청에 담긴 키는 그 키마다 WARN을
     * 남기고 던지지 않는다. 그 밖의 예외가 나면 호출자는 모든 키의 결과를 모른다(ADR music_upload/04 §6).
     *
     * @return 삭제가 확인된 키(원래 없던 키 포함). 지우지 못한 키는 빠진다(ADR music_upload/09 §5)
     */
    Set<ObjectKey> delete(List<ObjectKey> keys);

    /** 지운 객체의 내용이 남지 않는 저장소인지 확인한다. 아니면 IllegalStateException이다(ADR music_upload/04 §6). */
    void requirePermanentDeletes();
}
