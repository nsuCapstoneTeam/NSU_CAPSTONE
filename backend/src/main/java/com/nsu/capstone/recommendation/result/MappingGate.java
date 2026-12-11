package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.Keyphrase;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** AI에 검색 문구를 보내도 되는지 판정하는 관문. {@link SearchQuery}는 여기서만 만든다. */
@Slf4j
@Component
class MappingGate {

    Optional<SearchQuery> admit(Keyphrase keyphrase) {
        if (!keyphrase.mappingVerified()) {
            log.warn(
                    "검증되지 않은 매핑이거나 검증 범위 밖 선택이라 AI를 부르지 않았다: mappingVersion {}, text {}",
                    keyphrase.mappingVersion(),
                    keyphrase.text());
            return Optional.empty();
        }
        return Optional.of(new SearchQuery(keyphrase.text(), keyphrase.mappingVersion()));
    }
}
