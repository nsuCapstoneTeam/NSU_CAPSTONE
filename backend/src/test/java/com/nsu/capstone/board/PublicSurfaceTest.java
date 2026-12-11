package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.board.application.BoardPosts;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 게시판과 작성자 규칙을 나눈 세 패키지의 public 최상위 타입을 고정한다(14 게시판 API §10 "공개 타입", ADR
 * event_comments/00 결정 10). 나머지는 package-private라 다른 패키지가 import하면 컴파일이 실패한다.
 */
class PublicSurfaceTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "com.nsu.capstone.board.application, BoardCategory BoardPostKeyReusedException BoardPostSlice BoardPostView BoardPosts PostSubmission",
        "com.nsu.capstone.community.author, AuthorDisplay CommunityAuthors",
        "com.nsu.capstone.comment.application, CommentSlice CommentView EventComments"
    })
    void 패키지의_public_최상위_타입은_정해진_것뿐이다(String packageName, String expected)
            throws IOException, URISyntaxException, ClassNotFoundException {
        Path classes = Path.of(BoardPosts.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        List<String> classNames;
        try (Stream<Path> files = Files.list(classes.resolve(packageName.replace('.', '/')))) {
            classNames = files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".class") && !name.contains("$"))
                    .map(name -> name.substring(0, name.length() - ".class".length()))
                    .toList();
        }

        List<String> publicTypes = new ArrayList<>();
        for (String name : classNames) {
            Class<?> type =
                    Class.forName(packageName + "." + name, false, getClass().getClassLoader());
            if (Modifier.isPublic(type.getModifiers())) {
                publicTypes.add(name);
            }
        }

        assertThat(publicTypes).containsExactlyInAnyOrderElementsOf(Arrays.asList(expected.split(" ")));
    }
}
