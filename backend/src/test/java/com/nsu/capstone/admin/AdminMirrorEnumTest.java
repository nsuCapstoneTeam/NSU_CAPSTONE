package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.admin.artist.domain.EvidenceEventType;
import com.nsu.capstone.admin.artist.domain.EvidenceRevokeReason;
import com.nsu.capstone.admin.artist.domain.EvidenceVerificationType;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 증빙 거울 enum은 증빙 표의 CHECK 값과 같다(ADR admin_system/00 10번). 외부 계정 거울은 `switch`가 컴파일에서 지킨다. */
class AdminMirrorEnumTest extends AdminIntegrationTestBase {

    @ParameterizedTest
    @ValueSource(strings = {"ck_evidence_verifications_type", "ck_evidence_verification_audit_events_type"})
    void 확인_항목은_CHECK의_값과_같다(String constraint) {
        assertThat(literals(constraint)).containsExactlyInAnyOrderElementsOf(names(EvidenceVerificationType.values()));
    }

    /** 사건 종류와 취소 사유는 한 CHECK에 함께 있다. */
    @Test
    void 사건_종류와_취소_사유는_CHECK의_값과_같다() {
        assertThat(literals("ck_evidence_verification_audit_events_event_reason"))
                .containsExactlyInAnyOrderElementsOf(Stream.concat(
                                names(EvidenceEventType.values()).stream(),
                                names(EvidenceRevokeReason.values()).stream())
                        .toList());
    }

    private List<String> literals(String constraint) {
        String definition = jdbcTemplate.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?", String.class, constraint);
        Matcher literal = Pattern.compile("'([A-Z_]+)'").matcher(definition);
        return literal.results().map(match -> match.group(1)).distinct().toList();
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
