package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.verification.identity.IdentityName;
import java.util.List;
import org.junit.jupiter.api.Test;

class RegistryMatchTest {

    private final MusicTitle title = MusicTitle.of("Night Drive");

    private final IdentityName name = IdentityName.of("김가상");

    @Test
    void 음악이고_제호가_같고_저작자_중에_본인확인_이름이_있으면_일치한다() {
        RegistryRecord record = new RegistryRecord("음악", "Night Drive", List.of("박다른", "김가상"));

        assertThat(RegistryMatch.isMatched(record, title, name)).isTrue();
    }
}
