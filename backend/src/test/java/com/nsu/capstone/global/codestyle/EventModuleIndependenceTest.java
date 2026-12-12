package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR offers/00 결정 17: 행사 모듈은 섭외(offer) 모듈을 모른다. 섭외 모듈이 행사 모듈의 포트(`HasOffers`)를 구현하는
 * 방향만 허용한다. import 문만 본다(주석 제외).
 */
@DisplayName("행사 모듈은 섭외 모듈을 import하지 않는다")
class EventModuleIndependenceTest {

    private static final Pattern OFFER_IMPORT =
            Pattern.compile("^\\s*import\\s+(?:static\\s+)?com\\.nsu\\.capstone\\.offer\\b", Pattern.MULTILINE);

    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    static boolean importsOffer(String source) {
        return OFFER_IMPORT.matcher(COMMENTS.matcher(source).replaceAll(" ")).find();
    }

    @Test
    void 행사_소스에_섭외_import가_없다() throws IOException {
        Path backendRoot = LombokStyleFiles.backendRoot(Path.of("").toAbsolutePath());
        Path eventRoot = backendRoot.resolve("src/main/java/com/nsu/capstone/event");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(eventRoot)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (importsOffer(Files.readString(file))) {
                    offenders.add(backendRoot.relativize(file).toString());
                }
            }
        }

        assertThat(offenders).as("com.nsu.capstone.offer를 import하는 행사 소스").isEmpty();
    }

    @Test
    void 검사기는_import와_static_import를_잡고_주석은_무시한다() {
        assertThat(importsOffer("import com.nsu.capstone.offer.application.OfferService;\nclass A {}"))
                .isTrue();
        assertThat(importsOffer("import static com.nsu.capstone.offer.domain.OfferStatus.SENT;\nclass A {}"))
                .isTrue();
        assertThat(importsOffer(
                        "// import com.nsu.capstone.offer.X;\n/* import com.nsu.capstone.offer.Y; */\nclass A {}"))
                .isFalse();
        assertThat(importsOffer("import com.nsu.capstone.offerings.X;\nclass A {}"))
                .isFalse();
        assertThat(importsOffer("import com.nsu.capstone.event.application.HasOffers;\nclass A {}"))
                .isFalse();
    }
}
