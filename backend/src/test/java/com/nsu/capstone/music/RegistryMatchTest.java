package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.verification.identity.IdentityName;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class RegistryMatchTest {

    private final MusicTitle title = MusicTitle.of("Night Drive");

    private final IdentityName name = IdentityName.of("김가상");

    static Stream<RegistryRecord> 한_항목이_다른_레코드() {
        return Stream.of(
                new RegistryRecord("어문", "Night Drive", List.of("김가상")),
                new RegistryRecord("음악", "Night Drive 2", List.of("김가상")),
                new RegistryRecord("음악", "Night Drive", List.of("박다른", "김가상수")),
                new RegistryRecord("음악", "Night Drive", List.of()));
    }

    @ParameterizedTest
    @MethodSource("한_항목이_다른_레코드")
    void 분류_제호_이름_중_하나라도_다르면_불일치다(RegistryRecord record) {
        assertThat(RegistryMatch.isMatched(record, title, name)).isFalse();
    }

    @Test
    void 음악이고_제호가_같고_저작자_중에_본인확인_이름이_있으면_일치한다() {
        RegistryRecord record = new RegistryRecord("음악", "Night Drive", List.of("박다른", "김가상"));

        assertThat(RegistryMatch.isMatched(record, title, name)).isTrue();
    }
}
