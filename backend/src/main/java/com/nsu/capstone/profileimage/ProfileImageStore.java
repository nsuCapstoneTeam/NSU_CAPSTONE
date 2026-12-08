package com.nsu.capstone.profileimage;

import java.util.Collection;
import java.util.Set;

/** 이미지 객체 저장소. S3 구현과 꺼짐 구현이 있다. */
interface ProfileImageStore {

    /**
     * @param objectKeys 한 번에 1,000개까지
     * @return 지워진(또는 원래 없던) 키. 지우지 못한 키는 빠진다
     */
    Set<String> deleteAll(Collection<String> objectKeys);
}
