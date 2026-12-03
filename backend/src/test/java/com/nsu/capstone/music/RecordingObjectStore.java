package com.nsu.capstone.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 저장소 대역. 부른 키를 순서대로 남기고, 정해 둔 키는 실패한다. */
class RecordingObjectStore implements PrivateObjectStore {

    final List<String> puts = Collections.synchronizedList(new ArrayList<>());

    final Map<String, String> contentTypes = new ConcurrentHashMap<>();

    final List<String> deletes = Collections.synchronizedList(new ArrayList<>());

    /** 삭제 호출 하나가 받은 키들 */
    final List<List<String>> deleteCalls = Collections.synchronizedList(new ArrayList<>());

    final Map<String, RuntimeException> failures = new ConcurrentHashMap<>();

    final Set<String> existing = ConcurrentHashMap.newKeySet();

    final Set<String> deleteFailures = ConcurrentHashMap.newKeySet();

    /** 올리기 전에 부른다. 요청을 저장 중에 멈춰 둘 때 쓴다. */
    volatile Runnable beforePut = () -> {};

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
    public void delete(List<ObjectKey> keys) {
        List<String> values = keys.stream().map(ObjectKey::getValue).toList();
        deleteCalls.add(values);
        deletes.addAll(values);
        if (values.stream().anyMatch(deleteFailures::contains)) {
            throw new IllegalStateException("delete failed");
        }
    }

    @Override
    public void requirePermanentDeletes() {}

    void reset() {
        beforePut = () -> {};
        puts.clear();
        contentTypes.clear();
        deletes.clear();
        deleteCalls.clear();
        failures.clear();
        existing.clear();
        deleteFailures.clear();
    }
}
