package com.nsu.capstone.music;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.zip.GZIPInputStream;
import org.springframework.core.io.ByteArrayResource;

/** `src/test/resources/music`의 파일과 업로드 파일 대역 */
final class MusicFixtures {

    private MusicFixtures() {}

    /** `music/mp3/generate.sh`가 LAME으로 만든 파일 */
    static byte[] lameMp3(String name) {
        try (InputStream gzip = MusicFixtures.class.getResourceAsStream("/music/mp3/" + name + ".mp3.gz");
                InputStream audio = new GZIPInputStream(gzip)) {
            return audio.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static IncomingFile file(byte[] content) {
        return new IncomingFile(content.length, new ByteArrayResource(content));
    }
}
