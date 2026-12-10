package com.nsu.capstone.event.presentation;

import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.VenueType;
import com.nsu.capstone.event.domain.Visibility;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 행사 찾기와 지역별 행사 수가 함께 받는 조건의 API 문서(15 §3). 값 검사는 {@link EventSearchParameters}가 한다. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Parameter(
        name = "regionCode",
        in = ParameterIn.QUERY,
        description = "시·도 2자리 또는 시·군·구 5자리",
        schema = @Schema(type = "string"))
@Parameter(name = "startDateFrom", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "date"))
@Parameter(name = "startDateTo", in = ParameterIn.QUERY, schema = @Schema(type = "string", format = "date"))
@Parameter(
        name = "genres",
        in = ParameterIn.QUERY,
        array = @ArraySchema(schema = @Schema(implementation = Genre.class)))
@Parameter(
        name = "eventTypes",
        in = ParameterIn.QUERY,
        array = @ArraySchema(schema = @Schema(implementation = EventType.class)))
@Parameter(
        name = "venueTypes",
        in = ParameterIn.QUERY,
        array = @ArraySchema(schema = @Schema(implementation = VenueType.class)))
@Parameter(
        name = "feeMin",
        in = ParameterIn.QUERY,
        description = "예산 최대가 이 값 이상인 행사",
        schema = @Schema(type = "integer", format = "int64", minimum = "0", maximum = "1000000000"))
@Parameter(name = "visibility", in = ParameterIn.QUERY, schema = @Schema(implementation = Visibility.class))
@interface EventSearchConditionParameters {}
