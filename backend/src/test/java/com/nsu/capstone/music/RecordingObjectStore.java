package com.nsu.capstone.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** 저장소 대역. 부른 키를 순서대로 남기고, 정해 둔 키는 실패한다. */
class RecordingObjectStore implements PrivateObjectStore {

    final List<String> puts = Collections.synchronizedList(new ArrayList<>());

    final Map<String, String> contentTypes = new ConcurrentHashMap<>();

    /** {@link #read}가 돌려줄 내용. 없는 키는 읽을 수 없다. */
    final Map<String, byte[]> contents = new ConcurrentHashMap<>();

    /** 정하면 {@link #read}가 이 예외를 던진다. */
    volatile RuntimeException readFailure;

    /** {@link #read}를 부른 키 */
    final List<String> readKeys = Collections.synchronizedList(new ArrayList<>());

    /** 정해 둔 키는 내용 대신 이 결과를 돌려준다. */
    final Map<String, SourceRead> reads = new ConcurrentHashMap<>();

    final List<String> deletes = Collections.synchronizedList(new ArrayList<>());

    /** 삭제 호출 하나가 받은 키들 */
    final List<List<String>> deleteCalls = Collections.synchronizedList(new ArrayList<>());

    final Map<String, RuntimeException> failures = new ConcurrentHashMap<>();

    final Set<String> existing = ConcurrentHashMap.newKeySet();

    final Set<String> deleteFailures = ConcurrentHashMap.newKeySet();

    /** 던지지 않고 지우지 못했다고 답할 키 */
    final Set<String> deleteRefusals = ConcurrentHashMap.newKeySet();

    /** 올리기 전에 부른다. 요청을 저장 중에 멈춰 둘 때 쓴다. */
    volatile Runnable beforePut = () -> {};

    /** 지우기 전에 부른다. 정리 작업을 저장소 호출 중에 멈춰 둘 때 쓴다. */
    volatile Runnable beforeDelete = () -> {};

    @Override
    public boolean put(ObjectKey key, IncomingFile content, String contentType) {
        beforePut.run();
        puts.add(key.getValue());
        contentTypes.put(key.getValue(), contentType);
        if (failures.containsKey(key.getValue())) {
            throw failures.get(key.getValue());
        }
        return !existing.contains(key.getValue());
    }

    @Override
    public SourceRead read(ObjectKey key, long expectedSize) {
        readKeys.add(key.getValue());
        if (readFailure != null) {
            throw readFailure;
        }
        if (reads.containsKey(key.getValue())) {
            return reads.get(key.getValue());
        }
        byte[] content = contents.get(key.getValue());
        if (content == null) {
            return new SourceRead.Unavailable("NoSuchKey");
        }
        return content.length > expectedSize ? new SourceRead.Oversized() : new SourceRead.Bytes(content);
    }

    @Override
    public Set<ObjectKey> delete(List<ObjectKey> keys) {
        beforeDelete.run();
        List<String> values = keys.stream().map(ObjectKey::getValue).toList();
        deleteCalls.add(values);
        deletes.addAll(values);
        if (values.stream().anyMatch(deleteFailures::contains)) {
            throw new IllegalStateException("delete failed");
        }
        // 실제 저장소처럼 응답에서 새로 만든 키를 돌려준다. 받은 인스턴스와 같다고 기대하면 안 된다
        return keys.stream()
                .map(ObjectKey::getValue)
                .filter(value -> !deleteRefusals.contains(value))
                .map(ObjectKey::stored)
                .collect(Collectors.toSet());
    }

    @Override
    public void requirePermanentDeletes() {}

    void reset() {
        beforePut = () -> {};
        beforeDelete = () -> {};
        puts.clear();
        contentTypes.clear();
        contents.clear();
        reads.clear();
        readFailure = null;
        readKeys.clear();
        deletes.clear();
        deleteCalls.clear();
        failures.clear();
        existing.clear();
        deleteFailures.clear();
        deleteRefusals.clear();
    }
}
