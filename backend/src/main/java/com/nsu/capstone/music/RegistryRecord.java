package com.nsu.capstone.music;

import java.util.List;

/** 등록부가 돌려준 한 건. 저작자 이름과 제호가 로그에 실리지 않게 값을 가린다. */
record RegistryRecord(String classification, String title, List<String> holderNames) {

    @Override
    public String toString() {
        return "RegistryRecord[****]";
    }
}
