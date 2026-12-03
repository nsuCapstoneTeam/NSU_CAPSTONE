package com.nsu.capstone.music;

/** 저작권 등록부. 외부를 부를 수 있으므로 DB 트랜잭션 밖에서 부른다. */
interface CopyrightRegistry {

    RegistryLookup lookup(RegistrationNumber number);
}
