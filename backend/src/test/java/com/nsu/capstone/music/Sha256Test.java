package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class Sha256Test {

    @Test
    void 파일_내용의_SHA256을_16진수로_든다() throws IOException {
        IncomingFile file = MusicFixtures.file("abc".getBytes(StandardCharsets.US_ASCII));

        assertThat(Sha256.of(file).hex()).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
