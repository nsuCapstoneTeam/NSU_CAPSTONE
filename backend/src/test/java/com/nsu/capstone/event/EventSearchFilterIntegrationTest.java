package com.nsu.capstone.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("행사 찾기: 검색 조건(15 §3)")
class EventSearchFilterIntegrationTest extends EventSearchTestBase {

    private String registeredWith(String field, Object value) throws Exception {
        Map<String, Object> body = validBody();
        body.put(field, value);
        return registeredId(body);
    }

    private void expectInvalid(String... query) throws Exception {
        search(partner, query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("시·도 코드는 그 시·도 전체, 시·군·구 코드는 그 시·군·구의 행사만 나온다")
    void filtersByProvinceOrDistrict() throws Exception {
        String gangnam = registeredWith("regionCode", "11680");
        String mapo = registeredWith("regionCode", "11440");
        registeredWith("regionCode", "26350");

        assertThat(foundIds(partner, "regionCode=11")).containsExactlyInAnyOrder(gangnam, mapo);
        assertThat(foundIds(partner, "regionCode=11680")).containsExactly(gangnam);
    }

    @Test
    @DisplayName("시작 날짜(Asia/Seoul)가 두 날짜 사이인 행사만 나온다. 자정을 넘기는 행사는 시작한 날에 든다")
    void filtersByStartDate() throws Exception {
        String dayBefore = registeredId(startingAt("2026-11-05", "23:30"));
        String dayStart = registeredId(startingAt("2026-11-06", "00:00"));
        String lateNight = registeredId(startingAt("2026-11-06", "23:30"));
        String dayAfter = registeredId(startingAt("2026-11-07", "00:00"));

        assertThat(foundIds(partner, "startDateFrom=2026-11-06", "startDateTo=2026-11-06"))
                .containsExactly(dayStart, lateNight);
        assertThat(foundIds(partner, "startDateFrom=2026-11-06")).containsExactly(dayStart, lateNight, dayAfter);
        assertThat(foundIds(partner, "startDateTo=2026-11-05")).containsExactly(dayBefore);
        assertThat(foundIds(partner, "startDateFrom=2000-01-01", "startDateTo=2099-12-31"))
                .hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026-02-30", "2026/12/19", "1999-12-31", "2100-01-01", "20261219"})
    @DisplayName("형식이 틀리거나 범위 밖인 날짜는 400이다")
    void rejectsBadDates(String date) throws Exception {
        expectInvalid("startDateFrom=" + date);
        expectInvalid("startDateTo=" + date);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+02026-12-19", "12026-12-19", "-02026-12-19"})
    @DisplayName("연도가 네 자리가 아닌 날짜는 목록과 지역별 개수 모두 400이다")
    void rejectsDatesThatAreNotFourDigitYears(String date) throws Exception {
        for (String name : List.of("startDateFrom", "startDateTo")) {
            expectInvalid(name + "=" + date);
            perform("/api/v1/events/region-counts", partner, name + "=" + date)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("시작 날짜의 앞뒤가 바뀌었거나 날짜를 두 번 보내면 400이다")
    void rejectsReversedOrRepeatedDates() throws Exception {
        expectInvalid("startDateFrom=2026-12-31", "startDateTo=2026-12-19");
        expectInvalid("startDateFrom=2026-12-19", "startDateFrom=2026-12-19");
        expectInvalid("startDateTo=2026-12-19", "startDateTo=2026-12-19");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1\0", "\0\0", "1168\0", "ab", "abcde"})
    @DisplayName("숫자 2·5자리가 아닌 regionCode는 DB에 넘기지 않고 400이다")
    void rejectsRegionCodesThatAreNotDigits(String regionCode) throws Exception {
        expectInvalid("regionCode=" + regionCode);
        perform("/api/v1/events/region-counts", partner, "regionCode=" + regionCode)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("장르는 하나라도 겹치면, 행사 종류는 보낸 값 중 하나면 나온다")
    void filtersByGenresAndEventTypes() throws Exception {
        String balladRock = registeredWith("genres", List.of("BALLAD", "ROCK"));
        Map<String, Object> wedding = validBody();
        wedding.put("eventType", "WEDDING");
        wedding.put("genres", List.of("JAZZ"));
        String jazzWedding = registeredId(wedding);

        assertThat(foundIds(partner, "genres=ROCK")).containsExactly(balladRock);
        assertThat(foundIds(partner, "genres=POP")).isEmpty();
        for (String[] same :
                List.of(new String[] {"genres=BALLAD", "genres=POP"}, new String[] {"genres=BALLAD,POP"}, new String[] {
                    "genres=POP,BALLAD", "genres=BALLAD"
                })) {
            assertThat(foundIds(partner, same)).as(String.join("&", same)).containsExactly(balladRock);
        }
        assertThat(foundIds(partner, "eventTypes=WEDDING")).containsExactly(jazzWedding);
        assertThat(foundIds(partner, "eventTypes=WEDDING,UNIVERSITY_FESTIVAL"))
                .containsExactlyInAnyOrder(balladRock, jazzWedding);
    }

    @Test
    @DisplayName("장소 종류를 보내면 그중 하나인 행사만 나오고 장소 종류가 없는 행사는 빠진다")
    void filtersByVenueTypes() throws Exception {
        String outdoor = registeredWith("venueType", "OUTDOOR");
        String unset = registeredId(validBody());

        assertThat(foundIds(partner, "venueTypes=OUTDOOR")).containsExactly(outdoor);
        assertThat(foundIds(partner, "venueTypes=CAFE_BAR,OUTDOOR")).containsExactly(outdoor);
        assertThat(foundIds(partner, "venueTypes=CAFE_BAR")).isEmpty();
        assertThat(foundIds(partner)).containsExactlyInAnyOrder(outdoor, unset);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "genres=ballad",
                "genres= BALLAD",
                "genres=NOISE",
                "genres=",
                "genres=BALLAD,",
                "genres=BALLAD,,ROCK",
                "genres=,",
                "eventTypes=wedding",
                "eventTypes=",
                "eventTypes=WEDDING,",
                "venueTypes=outdoor",
                "venueTypes= OUTDOOR",
                "venueTypes=HALL",
                "venueTypes=",
                "venueTypes=OUTDOOR,"
            })
    @DisplayName("코드값은 대소문자까지 같아야 하고 빈 값은 400이다")
    void rejectsBadCodes(String query) throws Exception {
        expectInvalid(query);
    }

    @Test
    @DisplayName("feeMin은 예산 최대가 그 이상인 행사만 남긴다")
    void filtersByFeeMin() throws Exception {
        String id = registeredWith("budgetMax", 500000);

        assertThat(foundIds(partner, "feeMin=500000")).containsExactly(id);
        assertThat(foundIds(partner, "feeMin=500001")).isEmpty();
        assertThat(foundIds(partner, "feeMin=0")).containsExactly(id);
        assertThat(foundIds(partner, "feeMin=1000000000")).isEmpty();
    }

    @Test
    @DisplayName("등록자는 자기 PRIVATE 행사를 찾고, 다른 등록자에게는 나오지 않는다. visibility로 거른다")
    void ownerSeesOwnPrivateEventsAndVisibilityFilters() throws Exception {
        String open = registeredId(startingAt("2026-11-06", "18:00"));
        Map<String, Object> hidden = startingAt("2026-11-07", "18:00");
        hidden.put("visibility", "PRIVATE");
        String secret = registeredId(hidden);
        User stranger = newUser(UserRole.EVENT_PARTNER, "stranger@example.com");

        assertThat(foundIds(partner)).containsExactly(open, secret);
        assertThat(foundIds(stranger)).containsExactly(open);
        assertThat(foundIds(partner, "visibility=PRIVATE")).containsExactly(secret);
        assertThat(foundIds(partner, "visibility=PUBLIC")).containsExactly(open);
        assertThat(foundIds(stranger, "visibility=PRIVATE")).isEmpty();
    }

    @Test
    @DisplayName("조건 여러 개를 보내면 모두 맞는 행사만 나오고, 모르는 파라미터는 무시한다")
    void combinesConditionsAndIgnoresUnknownParameters() throws Exception {
        Map<String, Object> both = validBody();
        both.put("genres", List.of("BALLAD"));
        both.put("regionCode", "11440");
        String match = registeredId(both);
        registeredWith("genres", List.of("BALLAD"));
        registeredWith("regionCode", "11440");

        assertThat(foundIds(partner, "genres=BALLAD", "regionCode=11440")).containsExactly(match);
        assertThat(foundIds(partner, "venueType=OUTDOOR", "sort=name", "genre=JAZZ", "venueType=CAFE_BAR"))
                .hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "feeMin=-1",
                "feeMin=1000000001",
                "feeMin=1.5",
                "feeMin=abc",
                "feeMin=",
                "visibility=public",
                "visibility=ALL",
                "visibility="
            })
    @DisplayName("범위 밖 feeMin과 목록에 없는 visibility는 400이다")
    void rejectsBadFeeAndVisibility(String query) throws Exception {
        expectInvalid(query);
    }

    @Test
    @DisplayName("feeMin과 visibility를 두 번 보내면 400이다")
    void rejectsRepeatedFeeAndVisibility() throws Exception {
        expectInvalid("feeMin=0", "feeMin=0");
        expectInvalid("visibility=PUBLIC", "visibility=PUBLIC");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "99", "99999", "41111", "1", "116800", "1168O", "1%"})
    @DisplayName("지역 목록에 없는 코드는 400이다")
    void rejectsUnknownRegions(String code) throws Exception {
        expectInvalid("regionCode=" + code);
    }

    @Test
    @DisplayName("지역 코드를 두 번 보내면 같은 값이어도 400이다")
    void rejectsARepeatedRegion() throws Exception {
        expectInvalid("regionCode=11", "regionCode=11");
    }
}
