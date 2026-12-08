package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.music.domain.RightsBasis;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 다른 모듈이 import할 수 있는 타입은 권리 근거와 재생 주소(AudioUrls)다. 나머지는 package-private라 import하면 컴파일이 실패한다. */
class PublicSurfaceTest {

    @Test
    void 곡_모듈의_public_최상위_타입은_권리_근거와_재생_주소뿐이다() throws IOException, URISyntaxException, ClassNotFoundException {
        Path classes = Path.of(RightsBasis.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        Path module = classes.resolve("com/nsu/capstone/music");
        List<String> classNames;
        try (Stream<Path> files = Files.walk(module)) {
            classNames = files.map(path -> module.relativize(path).toString())
                    .filter(name -> name.endsWith(".class") && !name.contains("$"))
                    .map(name -> name.substring(0, name.length() - ".class".length())
                            .replace(module.getFileSystem().getSeparator(), "."))
                    .toList();
        }

        List<String> publicTypes = new ArrayList<>();
        for (String name : classNames) {
            Class<?> type = Class.forName(
                    "com.nsu.capstone.music." + name, false, getClass().getClassLoader());
            if (Modifier.isPublic(type.getModifiers())) {
                publicTypes.add(name);
            }
        }

        assertThat(publicTypes).containsExactlyInAnyOrder("domain.RightsBasis", "AudioUrls", "SignedAudioUrl");
    }
}
