package com.nsu.capstone.event.presentation;

import com.nsu.capstone.event.application.EventCursor;
import com.nsu.capstone.event.application.EventSearchCondition;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.VenueType;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.util.MultiValueMap;

/**
 * 행사 찾기의 쿼리 파라미터(15 §3.2·§4). 문자열로 받아 직접 검사한다. 타입 변환 실패가 Spring 표준 400이 되지
 * 않게 하고, 값 하나 파라미터의 반복을 잡기 위해서다.
 */
@RequiredArgsConstructor
class EventSearchParameters {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    private static final long MAX_FEE = 1_000_000_000L;
    // 길이만 보면 NUL이 든 값이 DB까지 가 500이 된다
    private static final Pattern PROVINCE_CODE = Pattern.compile("\\d{2}");
    private static final Pattern DISTRICT_CODE = Pattern.compile("\\d{5}");
    // LocalDate.parse가 받는 "+02026-12-19" 같은 부호·다섯 자리 연도를 먼저 막는다(15 §3, EventRequest의 DATE와 같은 패턴)
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    // 공연 가능 일정 API(11 §2.1)와 같은 날짜 범위
    private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(2099, 12, 31);

    private final MultiValueMap<String, String> parameters;

    EventSearchCondition condition() {
        String regionCode = single("regionCode");
        String provinceCode = null;
        String districtCode = null;
        if (regionCode != null) {
            if (PROVINCE_CODE.matcher(regionCode).matches()) {
                provinceCode = regionCode;
            } else if (DISTRICT_CODE.matcher(regionCode).matches()) {
                districtCode = regionCode;
            } else {
                throw invalid();
            }
        }
        LocalDate from = date("startDateFrom");
        LocalDate to = date("startDateTo");
        if (from != null && to != null && from.isAfter(to)) {
            throw invalid();
        }
        return new EventSearchCondition(
                provinceCode,
                districtCode,
                from,
                to,
                codes(Genre.class, "genres"),
                codes(EventType.class, "eventTypes"),
                codes(VenueType.class, "venueTypes"),
                feeMin(),
                visibility());
    }

    private @Nullable Long feeMin() {
        String value = single("feeMin");
        return value == null ? null : number(value, 0, MAX_FEE);
    }

    private @Nullable Visibility visibility() {
        String value = single("visibility");
        return value == null ? null : code(Visibility.class, value);
    }

    /** 여러 값 파라미터. 반복과 쉼표를 섞어 받고 같은 값은 한 번으로 본다. 빈 값과 목록에 없는 값은 400이다. */
    private <E extends Enum<E>> Set<E> codes(Class<E> type, String name) {
        Set<E> codes = EnumSet.noneOf(type);
        for (String value : parameters.getOrDefault(name, List.of())) {
            for (String code : value.split(",", -1)) {
                codes.add(code(type, code));
            }
        }
        return codes;
    }

    private static <E extends Enum<E>> E code(Class<E> type, String value) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private @Nullable LocalDate date(String name) {
        String value = single(name);
        if (value == null) {
            return null;
        }
        if (!DATE.matcher(value).matches()) {
            throw invalid();
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE)) {
                throw invalid();
            }
            return date;
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    @Nullable
    EventCursor cursor() {
        String value = single("cursor");
        return value == null ? null : EventCursor.parse(value);
    }

    int size() {
        String value = single("size");
        return value == null ? DEFAULT_SIZE : (int) number(value, 1, MAX_SIZE);
    }

    /** 값 하나 파라미터. 없으면 null이고, 두 번 보냈거나 비었으면 400이다. */
    private @Nullable String single(String name) {
        List<String> values = parameters.get(name);
        if (values == null) {
            return null;
        }
        if (values.size() != 1 || values.getFirst().isEmpty()) {
            throw invalid();
        }
        return values.getFirst();
    }

    private static long number(String value, long min, long max) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed < min || parsed > max) {
                throw invalid();
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
