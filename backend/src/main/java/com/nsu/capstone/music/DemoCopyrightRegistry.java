package com.nsu.capstone.music;

import java.util.List;
import lombok.RequiredArgsConstructor;

/** 시연용 가상 등록부. 서버 설정에 적힌 레코드 한 건만 있다(ADR music_upload/04 §9). */
@RequiredArgsConstructor
class DemoCopyrightRegistry implements CopyrightRegistry {

    private final MusicProperties.Demo record;

    @Override
    public RegistryLookup lookup(RegistrationNumber number) {
        if (!record.registrationNumber().equals(number.value())) {
            return new RegistryLookup.NotFound();
        }
        return new RegistryLookup.Found(
                new RegistryRecord(record.classification(), record.title(), List.of(record.holderName())),
                RegistrySource.DEMO);
    }
}
