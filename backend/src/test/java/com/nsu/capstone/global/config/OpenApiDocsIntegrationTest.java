package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.TestcontainersConfiguration;
import com.nsu.capstone.artist.schedule.ArtistScheduleStatus;
import com.nsu.capstone.board.application.BoardCategory;
import com.nsu.capstone.board.presentation.dto.BoardPostRequest;
import com.nsu.capstone.event.application.EventPeriod;
import com.nsu.capstone.event.domain.EventContent;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.Vocal;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@DisplayName("API 문서(Scalar·OpenAPI)")
class OpenApiDocsIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    private JsonNode operation(String method, String path) throws Exception {
        return apiDocs().path("paths").path(path).path(method);
    }

    /** 응답의 본문 스키마 이름. 본문이 없으면 빈 문자열이다. */
    private static String schemaName(JsonNode response) {
        for (JsonNode mediaType : response.path("content")) {
            String ref = mediaType.path("schema").path("$ref").asString("");
            return ref.substring(ref.lastIndexOf('/') + 1);
        }
        return "";
    }

    private static JsonNode parameter(JsonNode operation, String name) {
        for (JsonNode parameter : operation.path("parameters")) {
            if (parameter.path("name").asString("").equals(name)) {
                return parameter;
            }
        }
        throw new AssertionError("파라미터가 없다: " + name);
    }

    private JsonNode schema(String name) throws Exception {
        return apiDocs().path("components").path("schemas").path(name);
    }

    /**
     * OpenAPI 3.1은 type을 문자열이나 배열로 쓴다. 배열은 원소가 하나일 때만 그 값을 돌려준다.
     * 원래 타입과 보정 타입이 함께 나온 배열(예: ["integer","number"])은 배열 전체를 돌려줘 단일 타입 검사에서 실패하게 한다.
     */
    private static String type(JsonNode schema) {
        JsonNode type = schema.path("type");
        if (!type.isArray()) {
            return type.asString("");
        }
        return type.size() == 1 ? type.path(0).asString("") : type.toString();
    }

    /** OpenAPI 3.1의 type은 문자열이나 배열이다. 둘 다 집합으로 돌려주고, type이 없으면 빈 집합이다. */
    private static Set<String> types(JsonNode schema) {
        JsonNode type = schema.path("type");
        Set<String> types = new TreeSet<>();
        if (type.isArray()) {
            type.forEach(element -> types.add(element.asString()));
        } else if (!type.isMissingNode()) {
            types.add(type.asString());
        }
        return types;
    }

    /** 스키마의 enum 코드값. $ref면 components에서 찾아 읽는다. null 허용은 {@link #allowsNull}이 따로 본다. */
    private List<String> enumValues(JsonNode docs, JsonNode schema) {
        String ref = schema.path("$ref").asString("");
        JsonNode resolved = ref.isEmpty()
                ? schema
                : docs.path("components").path("schemas").path(ref.substring(ref.lastIndexOf('/') + 1));
        List<String> values = new ArrayList<>();
        resolved.path("enum").forEach(value -> {
            if (!value.isNull()) {
                values.add(value.asString());
            }
        });
        return values;
    }

    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
    }

    private JsonNode apiDocs() throws Exception {
        String json =
                mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(json);
    }

    @Test
    @DisplayName("로그인하지 않아도 OpenAPI JSON을 받는다")
    void servesOpenApiJsonWithoutLogin() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("로그인하지 않아도 Scalar 화면을 연다")
    void servesScalarPageWithoutLogin() throws Exception {
        mockMvc.perform(get("/scalar"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
    }

    @Test
    @DisplayName("로그인하지 않아도 Scalar 화면이 불러오는 스크립트를 받는다")
    void servesScalarScriptWithoutLogin() throws Exception {
        mockMvc.perform(get("/scalar/scalar.js")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("bearer JWT 인증 방식을 정의하고 모든 API에 기본으로 건다")
    void definesBearerJwtSchemeAndAppliesItGlobally() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(
                        jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme")
                        .value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat")
                        .value("JWT"))
                .andExpect(jsonPath("$.security[0].bearerAuth").isArray());
    }

    @Test
    @DisplayName("문서 첫 화면 설명에 오류 형식과 모든 API에 날 수 있는 500을 적는다")
    void describesErrorFormatAndServerErrorOnFirstPage() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath("$.info.title").value("NSU_CAPSTONE API"))
                .andExpect(jsonPath("$.info.description")
                        .value(allOf(
                                containsString("{code, message}"),
                                containsString("500 INTERNAL_SERVER_ERROR"),
                                containsString("503 SERVER_BUSY"))));
    }

    @Test
    @DisplayName("문서 첫 화면 설명에 요청 본문 상한 413과 프록시 413의 구분을 적는다")
    void describesRequestBodyLimitOnFirstPage() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath("$.info.description")
                        .value(allOf(
                                containsString("64KiB"),
                                containsString("413 REQUEST_BODY_TOO_LARGE"),
                                containsString("앞단 프록시가 먼저 거절한 `413`"))));
    }

    @Test
    @DisplayName("문서 첫 화면 설명에 모든 응답의 X-Request-Id 헤더를 적는다")
    void describesRequestIdHeaderOnFirstPage() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath("$.info.description")
                        .value(allOf(containsString("X-Request-Id"), containsString("서버 로그의 requestId"))));
    }

    @Test
    @DisplayName("공개 API(가입·로그인·토큰 재발급·로그아웃·OAuth)에는 인증 표시가 없고, 나머지는 기본 인증을 따른다")
    void marksOnlyNonPublicApisAsAuthenticated() throws Exception {
        List<String> publicApis = new ArrayList<>();
        List<String> publicApisWithAuth = new ArrayList<>();
        List<String> otherApis = new ArrayList<>();
        List<String> otherApisWithOverride = new ArrayList<>();
        for (Map.Entry<String, JsonNode> path : apiDocs().get("paths").properties()) {
            for (Map.Entry<String, JsonNode> operation : path.getValue().properties()) {
                String name = operation.getKey() + " " + path.getKey();
                JsonNode security = operation.getValue().get("security");
                // 외부 계정 연결의 Google 콜백도 로그인 없이 부르는 공개 API다(API 06 §4)
                if (path.getKey().startsWith("/api/v1/auth/")
                        || path.getKey().startsWith("/api/v1/external-accounts/oauth/callback/")) {
                    publicApis.add(name);
                    if (security == null || !security.isEmpty()) {
                        publicApisWithAuth.add(name);
                    }
                } else {
                    otherApis.add(name);
                    if (security != null) {
                        otherApisWithOverride.add(name);
                    }
                }
            }
        }

        assertThat(publicApis).hasSize(21);
        assertThat(publicApisWithAuth).isEmpty();
        assertThat(otherApis).hasSize(74);
        assertThat(otherApisWithOverride).isEmpty();
    }

    @Test
    @DisplayName("API를 기능별 한글 태그로 묶는다")
    void groupsApisByKoreanTags() throws Exception {
        List<String> mismatches = new ArrayList<>();
        for (Map.Entry<String, JsonNode> path : apiDocs().get("paths").properties()) {
            for (Map.Entry<String, JsonNode> operation : path.getValue().properties()) {
                String tags = operation.getValue().path("tags").toString();
                String expected = "[\"" + expectedTag(path.getKey()) + "\"]";
                if (!tags.equals(expected)) {
                    mismatches.add(operation.getKey() + " " + path.getKey() + " " + tags);
                }
            }
        }

        assertThat(mismatches).isEmpty();
    }

    private static String expectedTag(String path) {
        if (path.startsWith("/api/v1/auth/login")
                || path.equals("/api/v1/auth/refresh")
                || path.equals("/api/v1/auth/logout")) {
            return "로그인";
        }
        if (path.startsWith("/api/v1/auth/oauth/")) {
            return "OAuth";
        }
        if (path.startsWith("/api/v1/auth/signup/artist")) {
            return "아티스트 가입";
        }
        if (path.startsWith("/api/v1/auth/signup/event-partner")) {
            return "EVENT_PARTNER 가입";
        }
        if (path.startsWith("/api/v1/regions")) {
            return "지역";
        }
        if (path.startsWith("/api/v1/me/music")) {
            return "곡";
        }
        if (path.startsWith("/api/v1/me/ai-recommendation")) {
            return "AI 추천 설정";
        }
        if (path.startsWith("/api/v1/me/profile-image")) {
            return "프로필 이미지";
        }
        if (path.endsWith("/stage-plan")) {
            return "행사 무대 도면";
        }
        if (path.startsWith("/api/v1/me/event-partner-profile")) {
            return "EVENT_PARTNER 프로필";
        }
        if (path.startsWith("/api/v1/me/artist-profile") || path.equals("/api/v1/artists/{artistId}/profile")) {
            return "아티스트 프로필";
        }
        if (path.startsWith("/api/v1/me/artist-schedules")) {
            return "공연 가능 일정";
        }
        if (path.contains("external-accounts")) {
            return "외부 계정";
        }
        if (path.startsWith("/api/v1/me/identity-verification")) {
            return "실명 본인확인";
        }
        if (path.contains("performance-video-links")) {
            return "공연 영상 링크";
        }
        if (path.startsWith("/api/v1/artists/")) {
            return "Trust Profile";
        }
        if (path.endsWith("/recommendations")
                || path.contains("/recommendations/")
                || path.startsWith("/api/v1/instant-recommendations")) {
            return "추천";
        }
        if (path.startsWith("/api/v1/board-posts")) {
            return "게시판";
        }
        if (path.startsWith("/api/v1/me/saved-artists")) {
            return "관심 아티스트";
        }
        if (path.endsWith("/applications")
                || path.endsWith("/offers")
                || path.startsWith("/api/v1/offers/")
                || path.equals("/api/v1/me/offers")) {
            return "섭외";
        }
        if (path.startsWith("/api/v1/me/withdrawal")) {
            return "회원 탈퇴";
        }
        if (path.startsWith("/api/v1/me/evidence-verification-wishes")) {
            return "증빙 확인 희망 항목";
        }
        if (path.startsWith("/api/v1/comments/") || path.endsWith("/comments")) {
            return "댓글";
        }
        return "행사";
    }

    @ParameterizedTest(name = "{0} {1} → {2} {3}")
    @CsvSource(delimiter = '|', textBlock = """
        post   | /api/v1/events                         | 201 | EventResponse
        get    | /api/v1/events                         | 200 | EventSliceResponse
        get    | /api/v1/events/region-counts           | 200 | RegionCountsResponse
        get    | /api/v1/events/{eventId}               | 200 | EventResponse
        put    | /api/v1/events/{eventId}               | 200 | EventResponse
        put    | /api/v1/events/{eventId}/cancellation  | 200 | EventResponse
        delete | /api/v1/events/{eventId}               | 204 | ''
        get    | /api/v1/me/events                      | 200 | PageResponseEventResponse
        get    | /api/v1/regions                        | 200 | RegionListResponse
        post   | /api/v1/me/external-accounts/authorizations | 200 | AuthorizationResponse
        post   | /api/v1/me/external-accounts           | 201 | ExternalAccountResponse
        post   | /api/v1/me/external-accounts           | 200 | ExternalAccountResponse
        get    | /api/v1/me/external-accounts/{externalAccountId}/work-candidates | 200 | WorkCandidatesResponse
        put    | /api/v1/me/external-accounts/{externalAccountId}/works | 200 | ExternalAccountResponse
        delete | /api/v1/me/external-accounts/{externalAccountId} | 204 | ''
        get    | /api/v1/artists/{artistId}/external-accounts | 200 | ExternalAccountListResponse
        get    | /api/v1/me/identity-verification       | 200 | IdentityStatusResponse
        post   | /api/v1/me/identity-verification/attempts | 201 | StartedAttemptResponse
        put    | /api/v1/me/identity-verification/attempts/{identityVerificationId}/completion | 200 | IdentityStatusResponse
        get    | /api/v1/me/artist-profile              | 200 | ArtistProfileResponse
        put    | /api/v1/me/artist-profile              | 200 | ArtistProfileResponse
        delete | /api/v1/me/artist-profile              | 204 | ''
        get    | /api/v1/artists/{artistId}/profile     | 200 | ArtistProfileResponse
        get    | /api/v1/me/artist-schedules            | 200 | ArtistScheduleListResponse
        post   | /api/v1/me/artist-schedules            | 201 | ArtistScheduleListResponse
        put    | /api/v1/me/artist-schedules/{artistScheduleId} | 200 | ArtistScheduleResponse
        delete | /api/v1/me/artist-schedules/{artistScheduleId} | 204 | ''
        get    | /api/v1/artists/{artistId}/performance-video-links | 200 | PerformanceVideoLinkListResponse
        post   | /api/v1/me/performance-video-links     | 201 | PerformanceVideoLinkResponse
        delete | /api/v1/me/performance-video-links/{performanceVideoLinkId} | 204 | ''
        post   | /api/v1/events/{eventId}/comments      | 201 | CommentResponse
        get    | /api/v1/events/{eventId}/comments      | 200 | CommentSliceResponse
        get    | /api/v1/comments/{commentId}/replies   | 200 | CommentSliceResponse
        post   | /api/v1/comments/{commentId}/replies   | 201 | CommentResponse
        put    | /api/v1/comments/{commentId}           | 200 | CommentResponse
        delete | /api/v1/comments/{commentId}           | 204 | ''
        post   | /api/v1/events/{eventId}/recommendations | 201 | RecommendationResponse
        post   | /api/v1/instant-recommendations | 200 | InstantRecommendationResponse
        get    | /api/v1/instant-recommendations/music/{musicId}/audio-url | 200 | AudioUrlResponse
        get    | /api/v1/me/music | 200 | MusicListView
        get    | /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url | 200 | AudioUrlResponse
        post   | /api/v1/me/music | 201 | MusicView
        put    | /api/v1/me/music/{musicId}/copyright-registration | 200 | MusicView
        get    | /api/v1/me/ai-recommendation           | 200 | AiRecommendationResponse
        put    | /api/v1/me/ai-recommendation           | 200 | AiRecommendationResponse
        delete | /api/v1/me/ai-recommendation           | 204 | ''
        post   | /api/v1/board-posts                    | 201 | BoardPostResponse
        put    | /api/v1/board-posts/{postId}           | 200 | BoardPostResponse
        delete | /api/v1/board-posts/{postId}           | 204 | ''
        get    | /api/v1/board-posts                    | 200 | BoardPostSliceResponse
        get    | /api/v1/board-posts/{postId}           | 200 | BoardPostResponse
        get    | /api/v1/me/saved-artists               | 200 | PageResponseSavedArtistResponse
        put    | /api/v1/me/saved-artists/{artistId}    | 204 | ''
        delete | /api/v1/me/saved-artists/{artistId}    | 204 | ''
        post   | /api/v1/events/{eventId}/applications | 201 | OfferResponse
        post   | /api/v1/events/{eventId}/offers | 201 | OfferResponse
        get    | /api/v1/events/{eventId}/offers | 200 | PageResponseEventOfferResponse
        get    | /api/v1/me/offers                      | 200 | PageResponseMyOfferResponse
        put    | /api/v1/offers/{offerId}/cancellation  | 204 | ''
        put    | /api/v1/offers/{offerId}/rejection     | 204 | ''
        get    | /api/v1/me/evidence-verification-wishes | 200 | EvidenceVerificationWishListResponse
        put    | /api/v1/me/evidence-verification-wishes/{verificationType} | 204 | ''
        delete | /api/v1/me/evidence-verification-wishes/{verificationType} | 204 | ''
        get    | /api/v1/events/{eventId}/stage-plan    | 200 | StagePlanResponse
        put    | /api/v1/events/{eventId}/stage-plan    | 200 | StagePlanResponse
        delete | /api/v1/events/{eventId}/stage-plan    | 204 | ''
        """)
    @DisplayName("행사·지역·외부 계정·실명 본인확인·아티스트 프로필·공연 가능 일정·댓글·곡·AI 추천 설정 API의 성공 상태와 응답 스키마를 적는다")
    void documentsSuccessStatusAndSchema(String method, String path, String status, String schema) throws Exception {
        JsonNode responses = operation(method, path).path("responses");

        assertThat(responses.has(status))
                .as("응답 상태 목록 %s", responses.propertyNames())
                .isTrue();
        assertThat(schemaName(responses.path(status))).isEqualTo(schema);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post | /api/v1/me/music | file:binary,title:string,isCover:boolean,isOwnComposition:boolean,hasThirdPartyRights:boolean,isCollectivelyManaged:boolean,isRightsWarranted:boolean,rightsWarrantyVersion:string,licenseFiles:binary[] | file,title,isCover,isOwnComposition,hasThirdPartyRights,isCollectivelyManaged,isRightsWarranted,rightsWarrantyVersion
        put  | /api/v1/me/music/{musicId}/copyright-registration | registrationNumber:string,certificate:binary | registrationNumber,certificate
        put  | /api/v1/events/{eventId}/stage-plan | file:binary | file
        """)
    @DisplayName("곡 API의 multipart 파트 이름·타입·필수 여부를 계약(04 §2.1·§3.1)대로 적는다")
    void documentsMusicMultipartParts(String method, String path, String parts, String required) throws Exception {
        JsonNode body = operation(method, path).path("requestBody");
        JsonNode media = body.path("content").path("multipart/form-data");
        assertThat(media.isMissingNode()).as("requestBody %s", body).isFalse();
        assertThat(body.path("required").asBoolean(false)).isTrue();
        String ref = media.path("schema").path("$ref").asString("");
        JsonNode form = ref.isEmpty() ? media.path("schema") : schema(ref.substring(ref.lastIndexOf('/') + 1));

        Set<String> actualParts = new TreeSet<>();
        for (Map.Entry<String, JsonNode> property : form.path("properties").properties()) {
            actualParts.add(property.getKey() + ":" + partType(property.getValue()));
        }
        Set<String> actualRequired = new TreeSet<>();
        form.path("required").forEach(name -> actualRequired.add(name.asString()));

        assertThat(actualParts).containsExactlyInAnyOrder(parts.split(","));
        assertThat(actualRequired).containsExactlyInAnyOrder(required.split(","));
    }

    private static String partType(JsonNode schema) {
        if (type(schema).equals("array")) {
            return partType(schema.path("items")) + "[]";
        }
        return schema.path("format").asString("").equals("binary") ? "binary" : type(schema);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post   | /api/v1/events
        get    | /api/v1/events
        get    | /api/v1/events/region-counts
        get    | /api/v1/events/{eventId}
        put    | /api/v1/events/{eventId}
        put    | /api/v1/events/{eventId}/cancellation
        delete | /api/v1/events/{eventId}
        get    | /api/v1/me/events
        get    | /api/v1/regions
        post   | /api/v1/me/external-accounts/authorizations
        post   | /api/v1/me/external-accounts
        get    | /api/v1/me/external-accounts/{externalAccountId}/work-candidates
        put    | /api/v1/me/external-accounts/{externalAccountId}/works
        delete | /api/v1/me/external-accounts/{externalAccountId}
        get    | /api/v1/artists/{artistId}/external-accounts
        get    | /api/v1/me/identity-verification
        post   | /api/v1/me/identity-verification/attempts
        put    | /api/v1/me/identity-verification/attempts/{identityVerificationId}/completion
        get    | /api/v1/me/artist-profile
        put    | /api/v1/me/artist-profile
        delete | /api/v1/me/artist-profile
        get    | /api/v1/artists/{artistId}/profile
        get    | /api/v1/me/artist-schedules
        post   | /api/v1/me/artist-schedules
        put    | /api/v1/me/artist-schedules/{artistScheduleId}
        delete | /api/v1/me/artist-schedules/{artistScheduleId}
        get    | /api/v1/artists/{artistId}/performance-video-links
        post   | /api/v1/me/performance-video-links
        delete | /api/v1/me/performance-video-links/{performanceVideoLinkId}
        post   | /api/v1/events/{eventId}/comments
        get    | /api/v1/events/{eventId}/comments
        get    | /api/v1/comments/{commentId}/replies
        post   | /api/v1/comments/{commentId}/replies
        put    | /api/v1/comments/{commentId}
        delete | /api/v1/comments/{commentId}
        post   | /api/v1/events/{eventId}/recommendations
        get    | /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url
        post   | /api/v1/instant-recommendations
        get    | /api/v1/instant-recommendations/music/{musicId}/audio-url
        get    | /api/v1/me/music
        post   | /api/v1/me/music
        put    | /api/v1/me/music/{musicId}/copyright-registration
        get    | /api/v1/me/ai-recommendation
        put    | /api/v1/me/ai-recommendation
        delete | /api/v1/me/ai-recommendation
        post   | /api/v1/board-posts
        put    | /api/v1/board-posts/{postId}
        delete | /api/v1/board-posts/{postId}
        get    | /api/v1/board-posts
        get    | /api/v1/board-posts/{postId}
        get    | /api/v1/me/saved-artists
        put    | /api/v1/me/saved-artists/{artistId}
        delete | /api/v1/me/saved-artists/{artistId}
        post   | /api/v1/events/{eventId}/applications
        post   | /api/v1/events/{eventId}/offers
        get    | /api/v1/events/{eventId}/offers
        get    | /api/v1/me/offers
        put    | /api/v1/offers/{offerId}/cancellation
        put    | /api/v1/offers/{offerId}/rejection
        get    | /api/v1/me/evidence-verification-wishes
        put    | /api/v1/me/evidence-verification-wishes/{verificationType}
        delete | /api/v1/me/evidence-verification-wishes/{verificationType}
        """)
    @DisplayName("인증이 필요한 API에 401 AUTHENTICATION_REQUIRED를 적는다")
    void documentsUnauthorizedResponse(String method, String path) throws Exception {
        JsonNode unauthorized = operation(method, path).path("responses").path("401");

        assertThat(unauthorized.path("description").asString("")).contains("AUTHENTICATION_REQUIRED");
        assertThat(schemaName(unauthorized)).isEqualTo("ErrorResponse");
    }

    /** {@code ErrorResponse}에 필드를 더한 본문을 쓰는 응답. 키는 "method path status"다. */
    private static final Map<String, String> OWN_ERROR_BODIES =
            Map.of("post /api/v1/board-posts 422", "BoardPostKeyReusedResponse");

    /** 기대 오류는 "상태=설명에 들어갈 낱말,…;상태=…" 형식이다. 03 행사 API §9의 표와 검사 순서를 옮겼다. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post   | /api/v1/events                        | 400=VALIDATION_ERROR,EVENT_START_IN_PAST,ProblemDetail;403=ACCESS_DENIED;404=EVENT_NOT_FOUND;422=IDEMPOTENCY_KEY_REUSED;429=TOO_MANY_REQUESTS;503=EVENT_REGISTRATION_UNAVAILABLE
        get    | /api/v1/events                        | 400=VALIDATION_ERROR;503=EVENT_SEARCH_UNAVAILABLE
        get    | /api/v1/events/region-counts          | 400=VALIDATION_ERROR;503=EVENT_SEARCH_UNAVAILABLE
        get    | /api/v1/events/{eventId}              | 400=INVALID_EVENT_ID;404=EVENT_NOT_FOUND
        put    | /api/v1/events/{eventId}              | 400=INVALID_EVENT_ID,VALIDATION_ERROR,EVENT_START_IN_PAST,ProblemDetail;403=ACCESS_DENIED;404=EVENT_NOT_FOUND;409=EVENT_ALREADY_STARTED,EVENT_CANCELLED,EVENT_CHANGED;429=TOO_MANY_REQUESTS
        put    | /api/v1/events/{eventId}/cancellation | 400=INVALID_EVENT_ID;403=ACCESS_DENIED;404=EVENT_NOT_FOUND;409=EVENT_ALREADY_STARTED;429=TOO_MANY_REQUESTS
        delete | /api/v1/events/{eventId}              | 400=INVALID_EVENT_ID;403=ACCESS_DENIED;404=EVENT_NOT_FOUND;409=EVENT_HAS_OFFERS;429=TOO_MANY_REQUESTS;503=OFFER_BUSY
        get    | /api/v1/me/events                     | 400=VALIDATION_ERROR;403=ACCESS_DENIED
        get    | /api/v1/regions                       | ''
        post   | /api/v1/me/external-accounts/authorizations | 400=VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;409=EXTERNAL_ACCOUNT_CONNECTION_CHANGED;429=TOO_MANY_REQUESTS;503=EXTERNAL_PROVIDER_DISABLED,RATE_LIMIT_UNAVAILABLE
        post   | /api/v1/me/external-accounts          | 400=VALIDATION_ERROR,EXTERNAL_ACCOUNT_AUTHORIZATION_INVALID,EXTERNAL_ACCOUNT_URL_INVALID,ProblemDetail;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;409=EXTERNAL_ACCOUNT_CONNECTION_CHANGED,EXTERNAL_ACCOUNT_ALREADY_LINKED;422=YOUTUBE_CHANNEL_NOT_FOUND,SPOTIFY_ARTIST_NOT_FOUND;429=TOO_MANY_REQUESTS;503=EXTERNAL_PROVIDER_UNAVAILABLE,EXTERNAL_PROVIDER_DISABLED,RATE_LIMIT_UNAVAILABLE,EXTERNAL_ACCOUNT_BUSY
        get    | /api/v1/me/external-accounts/{externalAccountId}/work-candidates | 400=INVALID_EXTERNAL_ACCOUNT_ID;403=ACCESS_DENIED;404=EXTERNAL_ACCOUNT_NOT_FOUND;409=EXTERNAL_ACCOUNT_WORKS_NOT_SUPPORTED;429=TOO_MANY_REQUESTS;503=EXTERNAL_PROVIDER_UNAVAILABLE,EXTERNAL_PROVIDER_DISABLED,RATE_LIMIT_UNAVAILABLE
        put    | /api/v1/me/external-accounts/{externalAccountId}/works | 400=INVALID_EXTERNAL_ACCOUNT_ID,VALIDATION_ERROR,EXTERNAL_ACCOUNT_WORK_NOT_CANDIDATE,ProblemDetail;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=EXTERNAL_ACCOUNT_NOT_FOUND;409=EXTERNAL_ACCOUNT_WORKS_NOT_SUPPORTED;429=TOO_MANY_REQUESTS;503=EXTERNAL_PROVIDER_UNAVAILABLE,EXTERNAL_PROVIDER_DISABLED,RATE_LIMIT_UNAVAILABLE,EXTERNAL_ACCOUNT_BUSY
        delete | /api/v1/me/external-accounts/{externalAccountId} | 400=INVALID_EXTERNAL_ACCOUNT_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=EXTERNAL_ACCOUNT_NOT_FOUND;429=TOO_MANY_REQUESTS;503=RATE_LIMIT_UNAVAILABLE,EXTERNAL_ACCOUNT_BUSY
        get    | /api/v1/artists/{artistId}/external-accounts | 400=INVALID_ARTIST_ID;403=ACCESS_DENIED;404=ARTIST_NOT_FOUND
        get    | /api/v1/me/identity-verification      | 403=ACCESS_DENIED
        post   | /api/v1/me/identity-verification/attempts | 403=ACCESS_DENIED;409=IDENTITY_ALREADY_VERIFIED;429=TOO_MANY_REQUESTS;503=RATE_LIMIT_UNAVAILABLE
        put    | /api/v1/me/identity-verification/attempts/{identityVerificationId}/completion | 400=INVALID_IDENTITY_VERIFICATION_ID;403=ACCESS_DENIED;404=IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND;409=IDENTITY_VERIFICATION_ATTEMPT_EXPIRED,IDENTITY_VERIFICATION_NOT_COMPLETED;422=IDENTITY_VERIFICATION_FAILED,IDENTITY_VERIFICATION_REJECTED;429=TOO_MANY_REQUESTS;503=IDENTITY_VERIFICATION_UNAVAILABLE,RATE_LIMIT_UNAVAILABLE
        put    | /api/v1/me/artist-profile             | 400=VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED;429=TOO_MANY_REQUESTS;503=ARTIST_PROFILE_BUSY
        delete | /api/v1/me/artist-profile             | 403=ACCESS_DENIED;429=TOO_MANY_REQUESTS;503=ARTIST_PROFILE_BUSY
        put    | /api/v1/me/event-partner-profile      | 400=VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED;429=TOO_MANY_REQUESTS
        delete | /api/v1/me/event-partner-profile      | 403=ACCESS_DENIED;429=TOO_MANY_REQUESTS
        get    | /api/v1/me/artist-schedules          | 400=VALIDATION_ERROR;403=ACCESS_DENIED
        post   | /api/v1/me/artist-schedules          | 400=VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED;409=ARTIST_SCHEDULE_OVERLAP,ARTIST_SCHEDULE_DAILY_LIMIT_EXCEEDED;429=TOO_MANY_REQUESTS;503=ARTIST_SCHEDULE_BUSY
        put    | /api/v1/me/artist-schedules/{artistScheduleId} | 400=INVALID_ARTIST_SCHEDULE_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED;404=ARTIST_SCHEDULE_NOT_FOUND;409=ARTIST_SCHEDULE_OVERLAP,ARTIST_SCHEDULE_DAILY_LIMIT_EXCEEDED;429=TOO_MANY_REQUESTS;503=ARTIST_SCHEDULE_BUSY
        delete | /api/v1/me/artist-schedules/{artistScheduleId} | 400=INVALID_ARTIST_SCHEDULE_ID;403=ACCESS_DENIED;429=TOO_MANY_REQUESTS;503=ARTIST_SCHEDULE_BUSY
        get    | /api/v1/artists/{artistId}/performance-video-links | 400=INVALID_ARTIST_ID;403=ACCESS_DENIED;404=ARTIST_NOT_FOUND
        post   | /api/v1/me/performance-video-links    | 400=VALIDATION_ERROR,PERFORMANCE_VIDEO_LINK_URL_INVALID,ProblemDetail;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;409=PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS,PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED;429=TOO_MANY_REQUESTS;503=PERFORMANCE_VIDEO_LINK_BUSY
        delete | /api/v1/me/performance-video-links/{performanceVideoLinkId} | 400=INVALID_PERFORMANCE_VIDEO_LINK_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;429=TOO_MANY_REQUESTS;503=PERFORMANCE_VIDEO_LINK_BUSY
        post   | /api/v1/events/{eventId}/comments     | 400=INVALID_EVENT_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED,PROFILE_REQUIRED;404=EVENT_NOT_FOUND;429=TOO_MANY_REQUESTS;503=COMMENT_BUSY
        get    | /api/v1/events/{eventId}/comments     | 400=INVALID_EVENT_ID,VALIDATION_ERROR;404=EVENT_NOT_FOUND
        get    | /api/v1/comments/{commentId}/replies  | 400=INVALID_COMMENT_ID,VALIDATION_ERROR;404=COMMENT_NOT_FOUND
        post   | /api/v1/comments/{commentId}/replies  | 400=INVALID_COMMENT_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED,PROFILE_REQUIRED;404=COMMENT_NOT_FOUND;409=COMMENT_NOT_REPLYABLE;429=TOO_MANY_REQUESTS;503=COMMENT_BUSY
        put    | /api/v1/comments/{commentId}          | 400=INVALID_COMMENT_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED,PROFILE_REQUIRED;404=COMMENT_NOT_FOUND;429=TOO_MANY_REQUESTS;503=COMMENT_BUSY
        delete | /api/v1/comments/{commentId}          | 400=INVALID_COMMENT_ID;403=ACCESS_DENIED;404=COMMENT_NOT_FOUND;429=TOO_MANY_REQUESTS;503=COMMENT_BUSY
        post   | /api/v1/events/{eventId}/recommendations | 400=INVALID_EVENT_ID;403=ACCESS_DENIED;404=EVENT_NOT_FOUND;409=EVENT_ALREADY_STARTED,EVENT_CANCELLED,RECOMMENDATION_IN_PROGRESS;429=TOO_MANY_REQUESTS;503=RECOMMENDATION_UNAVAILABLE,RATE_LIMIT_UNAVAILABLE;504=RECOMMENDATION_TIMEOUT
        get    | /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url | 400=INVALID_EVENT_ID,INVALID_RECOMMENDATION_ID,INVALID_MUSIC_ID;403=ACCESS_DENIED;404=EVENT_NOT_FOUND,RECOMMENDATION_NOT_FOUND,MUSIC_NOT_FOUND;409=RECOMMENDATION_OUTDATED;429=TOO_MANY_REQUESTS;503=PLAYBACK_UNAVAILABLE
        post   | /api/v1/instant-recommendations | 400=VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED;415=ProblemDetail;429=TOO_MANY_REQUESTS;503=RECOMMENDATION_UNAVAILABLE,RATE_LIMIT_UNAVAILABLE;504=RECOMMENDATION_TIMEOUT
        get    | /api/v1/instant-recommendations/music/{musicId}/audio-url | 400=INVALID_MUSIC_ID,VALIDATION_ERROR;403=ACCESS_DENIED;404=MUSIC_NOT_FOUND;409=INSTANT_RECOMMENDATION_EXPIRED;429=TOO_MANY_REQUESTS;503=PLAYBACK_UNAVAILABLE
        get    | /api/v1/me/music | 403=ACCESS_DENIED
        post   | /api/v1/me/music | 400=VALIDATION_ERROR,UNSUPPORTED_AUDIO_FORMAT,REQUIRED_TERMS_NOT_AGREED,RIGHTS_LICENSE_REQUIRED,COVER_MUSIC_NOT_ACCEPTED,THIRD_PARTY_COMPOSITION_NOT_ACCEPTED,COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED,UNSUPPORTED_LICENSE_FORMAT,AUDIO_DURATION_OUT_OF_RANGE;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED;409=MUSIC_ALREADY_UPLOADED,MUSIC_LIMIT_EXCEEDED,MUSIC_RIGHTS_SUSPENDED,MUSIC_AUDIO_REJECTED;413=LICENSE_TOO_LARGE,ProblemDetail;429=TOO_MANY_REQUESTS;503=MUSIC_UPLOAD_UNAVAILABLE
        put    | /api/v1/me/music/{musicId}/copyright-registration | 400=INVALID_MUSIC_ID,VALIDATION_ERROR,UNSUPPORTED_CERTIFICATE_FORMAT,COPYRIGHT_REGISTRATION_MISMATCH;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED,IDENTITY_NAME_UNAVAILABLE;404=MUSIC_NOT_FOUND;409=MUSIC_RIGHTS_SUSPENDED,COPYRIGHT_REGISTRATION_ALREADY_USED;413=CERTIFICATE_TOO_LARGE,ProblemDetail;429=TOO_MANY_REQUESTS;503=COPYRIGHT_REGISTRY_UNAVAILABLE,COPYRIGHT_REGISTRATION_BUSY
        get    | /api/v1/me/ai-recommendation          | 403=ACCESS_DENIED
        put    | /api/v1/me/ai-recommendation          | 400=VALIDATION_ERROR,REQUIRED_TERMS_NOT_AGREED,ProblemDetail;403=ACCESS_DENIED;409=AI_RECOMMENDATION_STATE_CHANGED;429=TOO_MANY_REQUESTS;503=AI_RECOMMENDATION_BUSY
        delete | /api/v1/me/ai-recommendation          | 403=ACCESS_DENIED;429=TOO_MANY_REQUESTS;503=AI_RECOMMENDATION_BUSY
        post   | /api/v1/board-posts                   | 400=VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED,PROFILE_REQUIRED,DEMO_WRITE_NOT_ALLOWED;404=BOARD_POST_NOT_FOUND;422=IDEMPOTENCY_KEY_REUSED;429=TOO_MANY_REQUESTS;503=BOARD_POST_BUSY
        put    | /api/v1/board-posts/{postId}          | 400=INVALID_BOARD_POST_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,IDENTITY_VERIFICATION_REQUIRED,PROFILE_REQUIRED,DEMO_WRITE_NOT_ALLOWED;404=BOARD_POST_NOT_FOUND;429=TOO_MANY_REQUESTS;503=BOARD_POST_BUSY
        delete | /api/v1/board-posts/{postId}          | 400=INVALID_BOARD_POST_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=BOARD_POST_NOT_FOUND;429=TOO_MANY_REQUESTS;503=BOARD_POST_BUSY
        get    | /api/v1/board-posts                   | 400=VALIDATION_ERROR
        get    | /api/v1/board-posts/{postId}          | 400=INVALID_BOARD_POST_ID;404=BOARD_POST_NOT_FOUND
        get    | /api/v1/me/saved-artists              | 400=VALIDATION_ERROR;403=ACCESS_DENIED
        put    | /api/v1/me/saved-artists/{artistId}   | 400=INVALID_ARTIST_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=ARTIST_NOT_FOUND;409=SAVED_ARTIST_LIMIT_EXCEEDED;429=TOO_MANY_REQUESTS;503=SAVED_ARTIST_BUSY
        delete | /api/v1/me/saved-artists/{artistId}   | 400=INVALID_ARTIST_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;429=TOO_MANY_REQUESTS;503=SAVED_ARTIST_BUSY
        post   | /api/v1/events/{eventId}/applications | 400=INVALID_EVENT_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED,IDENTITY_VERIFICATION_REQUIRED,PROFILE_REQUIRED;404=EVENT_NOT_FOUND;409=EVENT_CANCELLED,EVENT_ALREADY_STARTED,OFFER_ALREADY_EXISTS,OFFER_REJECTED;429=TOO_MANY_REQUESTS;503=OFFER_BUSY
        post   | /api/v1/events/{eventId}/offers | 400=INVALID_EVENT_ID,VALIDATION_ERROR,ProblemDetail;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=EVENT_NOT_FOUND,ARTIST_NOT_FOUND;409=EVENT_CANCELLED,EVENT_ALREADY_STARTED,OFFER_ALREADY_EXISTS,OFFER_REJECTED;429=TOO_MANY_REQUESTS;503=OFFER_BUSY
        get    | /api/v1/events/{eventId}/offers | 400=INVALID_EVENT_ID,VALIDATION_ERROR;403=ACCESS_DENIED;404=EVENT_NOT_FOUND
        get    | /api/v1/me/offers | 400=VALIDATION_ERROR;403=ACCESS_DENIED
        put    | /api/v1/offers/{offerId}/cancellation | 400=INVALID_OFFER_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=OFFER_NOT_FOUND;409=OFFER_ALREADY_CLOSED;429=TOO_MANY_REQUESTS;503=OFFER_BUSY
        put    | /api/v1/offers/{offerId}/rejection | 400=INVALID_OFFER_ID;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;404=OFFER_NOT_FOUND;409=OFFER_ALREADY_CLOSED;429=TOO_MANY_REQUESTS;503=OFFER_BUSY
        get    | /api/v1/me/evidence-verification-wishes | 403=ACCESS_DENIED
        put    | /api/v1/me/evidence-verification-wishes/{verificationType} | 400=INVALID_VERIFICATION_TYPE;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;429=TOO_MANY_REQUESTS;503=EVIDENCE_VERIFICATION_WISH_BUSY
        delete | /api/v1/me/evidence-verification-wishes/{verificationType} | 400=INVALID_VERIFICATION_TYPE;403=ACCESS_DENIED,DEMO_WRITE_NOT_ALLOWED;429=TOO_MANY_REQUESTS;503=EVIDENCE_VERIFICATION_WISH_BUSY
        """)
    @DisplayName(
            "행사·지역·외부 계정·실명 본인확인·아티스트 프로필·공연 가능 일정·댓글·곡·AI 추천 설정 API의 오류 상태와 code를 계약(03 §9, 04 §4, 06 §10, 08 §4, 09 §4.1, 10 §7.2, 11 §4, 13 §4)대로 적는다")
    void documentsErrorResponsesFromContract(String method, String path, String errors) throws Exception {
        Map<String, List<String>> expected = new TreeMap<>();
        for (String entry : errors.split(";")) {
            if (!entry.isBlank()) {
                String[] statusAndWords = entry.split("=");
                expected.put(statusAndWords[0], List.of(statusAndWords[1].split(",")));
            }
        }
        JsonNode responses = operation(method, path).path("responses");
        Set<String> actual = new TreeSet<>();
        for (String status : responses.propertyNames()) {
            if (!status.startsWith("2") && !status.equals("401")) {
                actual.add(status);
            }
        }

        assertThat(actual).isEqualTo(expected.keySet());
        expected.forEach((status, words) -> {
            JsonNode response = responses.path(status);
            assertThat(response.path("description").asString("")).as(status).contains(words);
            // 설명에 낱말이 ProblemDetail뿐인 상태는 code 있는 오류가 없다
            String body = words.equals(List.of("ProblemDetail")) ? "ProblemDetail" : "ErrorResponse";
            body = OWN_ERROR_BODIES.getOrDefault(method + " " + path + " " + status, body);
            assertThat(schemaName(response)).as(status).isEqualTo(body);
        });
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post | /api/v1/me/music
        put  | /api/v1/me/music/{musicId}/copyright-registration
        """)
    @DisplayName("곡 업로드·등록 정보 제출의 413은 본문이 두 가지임을 적는다(04 §4)")
    void documentsBothBodiesOfMusicTooLarge(String method, String path) throws Exception {
        JsonNode content = operation(method, path).path("responses").path("413").path("content");

        assertThat(content.propertyNames()).containsExactlyInAnyOrder("application/json", "application/problem+json");
        assertThat(content.path("application/json").path("schema").path("$ref").asString(""))
                .endsWith("/ErrorResponse");
        assertThat(content.path("application/problem+json")
                        .path("schema")
                        .path("$ref")
                        .asString(""))
                .endsWith("/ProblemDetail");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post   | /api/v1/me/identity-verification/attempts
        put    | /api/v1/me/identity-verification/attempts/{identityVerificationId}/completion
        """)
    @DisplayName("실명 본인확인의 429 응답에 Retry-After 헤더(정수, 초)를 적는다")
    void documentsRetryAfterHeaderOfTooManyRequests(String method, String path) throws Exception {
        JsonNode header = operation(method, path)
                .path("responses")
                .path("429")
                .path("headers")
                .path("Retry-After");

        assertThat(header.isMissingNode()).as("429 응답 헤더 %s", header).isFalse();
        assertThat(type(header.path("schema"))).isEqualTo("integer");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post | /api/v1/auth/refresh | 200 | LoginResponse | 400=VALIDATION_ERROR,ProblemDetail;401=REFRESH_TOKEN_INVALID
        post | /api/v1/auth/logout  | 204 | ''            | 400=VALIDATION_ERROR,ProblemDetail
        """)
    @DisplayName("토큰 재발급·로그아웃 API의 성공·오류 응답을 계약(07 §4·§5)대로 적는다")
    void documentsTokenResponsesFromContract(String method, String path, String success, String schema, String errors)
            throws Exception {
        Map<String, List<String>> expected = new TreeMap<>();
        for (String entry : errors.split(";")) {
            String[] statusAndWords = entry.split("=");
            expected.put(statusAndWords[0], List.of(statusAndWords[1].split(",")));
        }
        JsonNode responses = operation(method, path).path("responses");

        assertThat(responses.propertyNames()).containsExactlyInAnyOrderElementsOf(concat(success, expected.keySet()));
        assertThat(schemaName(responses.path(success))).isEqualTo(schema);
        expected.forEach((status, words) -> {
            JsonNode response = responses.path(status);
            assertThat(response.path("description").asString("")).as(status).contains(words);
            assertThat(schemaName(response)).as(status).isEqualTo("ErrorResponse");
        });
    }

    private static List<String> concat(String first, Set<String> rest) {
        List<String> all = new ArrayList<>(rest);
        all.add(first);
        return all;
    }

    @Test
    @DisplayName("등록의 Idempotency-Key 헤더를 필수로 적는다")
    void marksIdempotencyKeyAsRequired() throws Exception {
        JsonNode key = parameter(operation("post", "/api/v1/events"), "Idempotency-Key");

        assertThat(key.path("in").asString("")).isEqualTo("header");
        assertThat(key.path("required").asBoolean(false)).isTrue();
    }

    @Test
    @DisplayName("게시글 작성의 Idempotency-Key 헤더, 본문 세 필드, category 허용 값을 적는다(14 §3·§5)")
    void documentsBoardPostRequest() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode key = parameter(operation("post", "/api/v1/board-posts"), "Idempotency-Key");
        JsonNode request = docs.path("components").path("schemas").path("BoardPostRequest");
        Set<String> required = new TreeSet<>();
        request.path("required").forEach(field -> required.add(field.asString()));

        assertThat(key.path("required").asBoolean(false)).isTrue();
        assertThat(required).containsExactlyInAnyOrder("category", "title", "body");
        assertThat(enumValues(docs, request.path("properties").path("category")))
                .isEqualTo(names(BoardCategory.class));
        // 문서 출력은 값을 문자열로 나열해도 같다. 그래서 enum을 가리키는지는 어노테이션으로 본다(00 §10.1)
        Schema category = BoardPostRequest.class.getDeclaredField("category").getAnnotation(Schema.class);
        assertThat(category.allowableValues()).isEmpty();
        assertThat(category.implementation()).isEqualTo(BoardCategory.class);
    }

    @Test
    @DisplayName("게시글 수정은 Idempotency-Key 없이 작성과 같은 본문 세 필드를 받고, 모든 글 응답의 editedAt은 문자열이거나 null이다(14 §14)")
    void documentsBoardPostEdit() throws Exception {
        JsonNode edit = operation("put", "/api/v1/board-posts/{postId}");
        Set<String> parameters = new TreeSet<>();
        edit.path("parameters")
                .forEach(parameter -> parameters.add(parameter.path("name").asString()));
        Set<String> required = new TreeSet<>();
        schema("BoardPostRequest").path("required").forEach(field -> required.add(field.asString()));

        assertThat(parameters).doesNotContain("Idempotency-Key");
        assertThat(edit.path("requestBody")
                        .path("content")
                        .path("application/json")
                        .path("schema")
                        .path("$ref")
                        .asString(""))
                .endsWith("/BoardPostRequest");
        assertThat(required).containsExactlyInAnyOrder("category", "title", "body");
        assertThat(types(schema("BoardPostResponse").path("properties").path("editedAt")))
                .containsExactlyInAnyOrder("string", "null");
        assertThat(edit.path("tags").get(0).asString()).isEqualTo("게시판");
    }

    @Test
    @DisplayName("게시글 목록의 size를 1~100, 기본 20인 정수로, category를 허용 값으로 적고 다음 쪽 커서는 null일 수 있다(14 §13)")
    void documentsBoardPostListQuery() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode list = operation("get", "/api/v1/board-posts");
        JsonNode size = parameter(list, "size").path("schema");

        assertThat(type(size)).as(size.toString()).isEqualTo("integer");
        assertThat(size.path("minimum").asInt(-1)).as(size.toString()).isEqualTo(1);
        assertThat(size.path("maximum").asInt(-1)).as(size.toString()).isEqualTo(100);
        assertThat(size.path("default").asInt(-1)).as(size.toString()).isEqualTo(20);
        assertThat(enumValues(docs, parameter(list, "category").path("schema"))).isEqualTo(names(BoardCategory.class));
        assertThat(types(schema("BoardPostSliceResponse").path("properties").path("nextCursor")))
                .containsExactlyInAnyOrder("string", "null");
    }

    @Test
    @DisplayName("게시글 목록의 q를 문자열(선택, minLength 1, maxLength 없음)로 적고 쿼리 전체를 받는 인자는 적지 않는다(14 §13.4)")
    void documentsBoardPostSearchQuery() throws Exception {
        JsonNode list = operation("get", "/api/v1/board-posts");
        JsonNode query = parameter(list, "q");
        JsonNode schema = query.path("schema");

        assertThat(type(schema)).as(query.toString()).isEqualTo("string");
        assertThat(query.path("required").asBoolean(false)).as(query.toString()).isFalse();
        assertThat(schema.path("minLength").asInt(-1)).as(query.toString()).isEqualTo(1);
        assertThat(schema.has("maxLength")).as(query.toString()).isFalse();
        assertThat(query.path("description").asString())
                .contains("앞뒤 공백을 지운 뒤 1~100자")
                .contains("§13.4");
        assertThat(list.path("responses").path("400").path("description").asString())
                .contains("q");
        List<String> names = new ArrayList<>();
        list.path("parameters")
                .forEach(parameter -> names.add(parameter.path("name").asString()));
        assertThat(names).containsExactlyInAnyOrder("cursor", "size", "category", "q");
    }

    @Test
    @DisplayName("게시글 작성 201에 상세 경로 Location 헤더를 적는다(14 §5)")
    void documentsLocationOfCreatedBoardPost() throws Exception {
        JsonNode created =
                operation("post", "/api/v1/board-posts").path("responses").path("201");

        assertThat(type(created.path("headers").path("Location").path("schema")))
                .isEqualTo("string");
    }

    @Test
    @DisplayName("게시글 422 본문에는 postId가 있다(14 §7.2)")
    void documentsPostIdOfBoardPostKeyReused() throws Exception {
        assertThat(schema("BoardPostKeyReusedResponse").path("properties").propertyNames())
                .containsExactlyInAnyOrder("code", "message", "postId");
    }

    @Test
    @DisplayName("게시글 작성자 스키마는 댓글의 Author와 섞이지 않고, name만 null일 수 있다(14 §4)")
    void documentsBoardPostAuthorSeparately() throws Exception {
        JsonNode properties = schema("BoardPostAuthor").path("properties");

        assertThat(properties.propertyNames()).containsExactlyInAnyOrder("role", "name");
        assertThat(types(properties.path("name"))).containsExactlyInAnyOrder("string", "null");
        assertThat(types(properties.path("role"))).isNotEmpty().doesNotContain("null");
    }

    @Test
    @DisplayName("행사 등록·수정 본문의 필수 필드를 계약(03 §3.1)대로 적는다")
    void marksRequiredEventRequestFields() throws Exception {
        Set<String> required = new TreeSet<>();
        schema("EventRequest").path("required").forEach(field -> required.add(field.asString()));

        assertThat(required)
                .containsExactlyInAnyOrder(
                        "name",
                        "eventType",
                        "startDate",
                        "startTime",
                        "endDate",
                        "endTime",
                        "performanceMinutes",
                        "venue",
                        "regionCode",
                        "genres",
                        "budgetMin",
                        "budgetMax",
                        "expectedAudience",
                        "description",
                        "visibility");
    }

    @Test
    @DisplayName("아티스트 프로필 수정 본문의 필수 필드를 계약(09 §2)대로 적는다")
    void documentsArtistProfileRequest() throws Exception {
        Set<String> required = new TreeSet<>();
        schema("ArtistProfileRequest").path("required").forEach(field -> required.add(field.asString()));

        assertThat(required).containsExactlyInAnyOrder("name", "artistTypes", "genres", "regionCodes");
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "ArtistProfileResponse, name, string",
        "ArtistProfileResponse, bio, string",
        "ArtistProfileResponse, feeMin, integer",
        "ArtistProfileResponse, feeMax, integer",
        "ArtistProfileResponse, updatedAt, string",
        "ArtistProfileRequest, bio, string",
        "ArtistProfileRequest, feeMin, integer",
        "ArtistProfileRequest, feeMax, integer",
        "EventPartnerProfileResponse, name, string",
        "EventPartnerProfileResponse, organization, string",
        "EventPartnerProfileResponse, bio, string",
        "EventPartnerProfileResponse, updatedAt, string",
        "EventPartnerProfileRequest, organization, string",
        "EventPartnerProfileRequest, bio, string"
    })
    @DisplayName("null일 수 있는 아티스트·EVENT_PARTNER 프로필 필드는 스키마 type에 null을 함께 적는다(09 §2·§3, 05 §2·§3)")
    void documentsNullableProfileFields(String schemaName, String field, String type) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path(field);

        assertThat(types(property)).as(property.toString()).containsExactlyInAnyOrder(type, "null");
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "ArtistProfileResponse, artistTypes",
        "ArtistProfileResponse, genres",
        "ArtistProfileResponse, regionCodes",
        "ArtistProfileRequest, name",
        "ArtistProfileRequest, artistTypes",
        "ArtistProfileRequest, genres",
        "ArtistProfileRequest, regionCodes",
        "EventPartnerProfileResponse, eventTypes",
        "EventPartnerProfileResponse, regionCodes",
        "EventPartnerProfileRequest, name",
        "EventPartnerProfileRequest, eventTypes",
        "EventPartnerProfileRequest, regionCodes"
    })
    @DisplayName("null이 될 수 없는 아티스트·EVENT_PARTNER 프로필 필드의 스키마 type에는 null을 적지 않는다")
    void doesNotDocumentNullForNonNullableProfileFields(String schemaName, String field) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path(field);

        assertThat(types(property)).as(property.toString()).isNotEmpty().doesNotContain("null");
    }

    @Test
    @DisplayName("공연 가능 일정 본문의 필수 필드를 계약(11 §2.2)대로 적는다")
    void documentsArtistScheduleRequestFields() throws Exception {
        Set<String> itemRequired = new TreeSet<>();
        schema("ArtistScheduleRequest").path("required").forEach(field -> itemRequired.add(field.asString()));
        Set<String> batchRequired = new TreeSet<>();
        schema("ArtistScheduleBatchRequest").path("required").forEach(field -> batchRequired.add(field.asString()));

        assertThat(itemRequired).containsExactlyInAnyOrder("startDate", "startTime", "endDate", "endTime", "status");
        assertThat(batchRequired).containsExactly("items");
    }

    @ParameterizedTest(name = "{0}.title")
    @CsvSource({"ArtistScheduleRequest", "ArtistScheduleResponse"})
    @DisplayName("공연 가능 일정의 일정 이름은 스키마 type에 null을 함께 적는다(11 §3)")
    void documentsNullableArtistScheduleTitle(String schemaName) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path("title");

        assertThat(types(property)).as(property.toString()).containsExactlyInAnyOrder("string", "null");
    }

    @Test
    @DisplayName("공연 영상 링크 추가 본문의 url·title은 필수이고, 응답의 vimeoHash만 null일 수 있다(17 §2·§3)")
    void documentsPerformanceVideoLinkFields() throws Exception {
        Set<String> required = new TreeSet<>();
        schema("PerformanceVideoLinkRequest").path("required").forEach(field -> required.add(field.asString()));
        JsonNode response = schema("PerformanceVideoLinkResponse").path("properties");

        assertThat(required).containsExactly("title", "url");
        assertThat(types(response.path("vimeoHash"))).containsExactlyInAnyOrder("string", "null");
        for (String field : List.of("id", "platform", "videoId", "title", "url")) {
            assertThat(types(response.path(field))).as(field).isNotEmpty().doesNotContain("null");
        }
    }

    @Test
    @DisplayName("공연 가능 일정 요청의 상태는 BOOKED를 뺀 세 값만, 응답의 상태는 네 값을 적는다(11 §2.2)")
    void documentsArtistScheduleStatusValues() throws Exception {
        JsonNode docs = apiDocs();
        List<String> requestable = names(ArtistScheduleStatus.class).stream()
                .filter(name -> !name.equals("BOOKED"))
                .toList();

        assertThat(enumValues(
                        docs, schema("ArtistScheduleRequest").path("properties").path("status")))
                .isEqualTo(requestable);
        assertThat(enumValues(
                        docs,
                        schema("ArtistScheduleResponse").path("properties").path("status")))
                .isEqualTo(names(ArtistScheduleStatus.class));
    }

    @Test
    @DisplayName("공연 가능 일정 조회의 from·to는 필수이고, 수정·삭제의 경로 변수 이름은 artistScheduleId다")
    void documentsArtistScheduleParameters() throws Exception {
        JsonNode list = operation("get", "/api/v1/me/artist-schedules");
        for (String name : List.of("from", "to")) {
            assertThat(parameter(list, name).path("required").asBoolean(false))
                    .as(name)
                    .isTrue();
        }
        for (String method : List.of("put", "delete")) {
            JsonNode id =
                    parameter(operation(method, "/api/v1/me/artist-schedules/{artistScheduleId}"), "artistScheduleId");
            assertThat(id.path("in").asString("")).as(method).isEqualTo("path");
        }
    }

    @ParameterizedTest
    @CsvSource({"performanceMinutes", "budgetMin", "budgetMax", "expectedAudience"})
    @DisplayName("행사 본문의 정수 필드를 integer로 적는다")
    void documentsIntegerEventRequestFields(String field) throws Exception {
        JsonNode property = schema("EventRequest").path("properties").path(field);

        assertThat(type(property)).as(property.toString()).isEqualTo("integer");
    }

    /**
     * EventContent의 enum 컴포넌트에서 뽑는다. 요청 본문 필드 이름은 컴포넌트 이름과 같다. 새 enum 필드의 @Schema를
     * 빠뜨리면 이 목록에 자동으로 들어와 허용 값이 문서에 없다는 이유로 실패한다.
     */
    static Stream<Arguments> codeFields() {
        return Arrays.stream(EventContent.class.getRecordComponents())
                .filter(component -> component.getType().isEnum())
                .map(component -> Arguments.of(component.getName(), component.getType()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("codeFields")
    @DisplayName("행사 본문의 코드값 필드에 허용 값을 적는다")
    void documentsAllowedValuesOfCodeFields(String field, Class<? extends Enum<?>> type) throws Exception {
        JsonNode docs = apiDocs();
        JsonNode property = docs.path("components")
                .path("schemas")
                .path("EventRequest")
                .path("properties")
                .path(field);

        assertThat(enumValues(docs, property)).as(property.toString()).isEqualTo(names(type));
    }

    @Test
    @DisplayName("즉시 추천 본문의 코드값 필드에 허용 값을 적는다(02 §8.2)")
    void documentsAllowedValuesOfInstantRecommendationCodes() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode properties = docs.path("components")
                .path("schemas")
                .path("InstantRecommendationRequest")
                .path("properties");

        assertThat(enumValues(docs, properties.path("eventType"))).isEqualTo(names(EventType.class));
        assertThat(enumValues(docs, properties.path("genres").path("items"))).isEqualTo(names(Genre.class));
        assertThat(enumValues(docs, properties.path("mood"))).isEqualTo(names(Mood.class));
        assertThat(enumValues(docs, properties.path("tempo"))).isEqualTo(names(Tempo.class));
        assertThat(enumValues(docs, properties.path("vocal"))).isEqualTo(names(Vocal.class));
    }

    @Test
    @DisplayName("즉시 추천의 415는 code 없는 ProblemDetail 본문임을 적는다(02 §8.4)")
    void documentsInstantRecommendationUnsupportedMediaTypeAsProblemDetail() throws Exception {
        JsonNode response = operation("post", "/api/v1/instant-recommendations")
                .path("responses")
                .path("415");

        assertThat(response.path("description").asString("")).contains("code 없는 ProblemDetail");
        assertThat(response.path("content").propertyNames()).containsExactly("application/problem+json");
        assertThat(schemaName(response)).isEqualTo("ProblemDetail");
    }

    @Test
    @DisplayName("즉시 추천 본문의 genres는 null을 허용하고 3개 이하의 중복 없는 배열이다(02 §8.2)")
    void documentsOptionalGenresOfInstantRecommendation() throws Exception {
        JsonNode genres =
                schema("InstantRecommendationRequest").path("properties").path("genres");

        assertThat(types(genres)).as(genres.toString()).containsExactlyInAnyOrder("array", "null");
        assertThat(genres.path("maxItems").asInt()).as(genres.toString()).isEqualTo(3);
        assertThat(genres.path("uniqueItems").asBoolean()).as(genres.toString()).isTrue();
    }

    /**
     * 스키마가 null을 허용하는지. 기준(ADR event_management/05): type에 "null"이 있고 enum이 있으면 enum에도 null이
     * 있거나, anyOf·oneOf에 {"type": "null"}이 있다. $ref만 있는 속성은 null을 적을 수 없어 허용하지 않는 것으로 본다.
     */
    private static boolean allowsNull(JsonNode property) {
        boolean typeAllowsNull = typeNames(property).contains("null");
        boolean hasEnum = property.has("enum");
        boolean enumAllowsNull = false;
        for (JsonNode value : property.path("enum")) {
            enumAllowsNull |= value.isNull();
        }
        if (typeAllowsNull && (!hasEnum || enumAllowsNull)) {
            return true;
        }
        for (String combinator : List.of("anyOf", "oneOf")) {
            for (JsonNode branch : property.path(combinator)) {
                if (typeNames(branch).contains("null")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> typeNames(JsonNode schema) {
        JsonNode type = schema.path("type");
        List<String> names = new ArrayList<>();
        if (type.isArray()) {
            type.forEach(name -> names.add(name.asString("")));
        } else if (type.isString()) {
            names.add(type.asString());
        }
        return names;
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "EventRequest,artistType",
        "EventRequest,mood",
        "EventRequest,tempo",
        "EventRequest,vocal",
        "EventResponse,artistType",
        "EventResponse,mood",
        "EventResponse,tempo",
        "EventResponse,vocal",
        "InstantRecommendationRequest,eventType",
        "InstantRecommendationRequest,mood",
        "InstantRecommendationRequest,tempo",
        "InstantRecommendationRequest,vocal"
    })
    @DisplayName("고르지 않을 수 있는 코드값 필드는 문서에서 null을 허용한다")
    void nullableCodeFieldsAcceptNull(String schemaName, String field) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path(field);

        assertThat(allowsNull(property)).as(property.toString()).isTrue();
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "EventRequest,eventType",
        "EventRequest,visibility",
        "EventResponse,eventType",
        "EventResponse,visibility"
    })
    @DisplayName("필수 코드값 필드는 문서에서 null을 허용하지 않는다")
    void requiredCodeFieldsRejectNull(String schemaName, String field) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path(field);

        assertThat(allowsNull(property)).as(property.toString()).isFalse();
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "CommentResponse, parentId, string",
        "CommentResponse, body, string",
        "CommentResponse, editedAt, string",
        "CommentResponse, replyCount, integer",
        "Author, name, string",
        "CommentSliceResponse, nextCursor, string"
    })
    @DisplayName("null일 수 있는 댓글 응답 필드는 스키마 type에 null을 함께 적는다(10 §4·§5)")
    void documentsNullableCommentFields(String schemaName, String field, String type) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path(field);

        assertThat(types(property)).as(property.toString()).containsExactlyInAnyOrder(type, "null");
    }

    @ParameterizedTest(name = "Details.{0}")
    @CsvSource({
        "rehearsal, string",
        "stageSize, string",
        "isPaProvided, boolean",
        "microphones, string",
        "instruments, string",
        "isWaitingRoomProvided, boolean",
        "isMealProvided, boolean",
        "isTransportationFeeProvided, boolean",
        "isAccommodationProvided, boolean",
        "otherConditions, string"
    })
    @DisplayName("행사 응답 선택정보(details)의 하위 필드는 스키마 type에 null을 함께 적는다(03 §3.4, 22 §3.2)")
    void documentsNullableEventDetailsFields(String field, String type) throws Exception {
        JsonNode docs = apiDocs();
        String ref = schema("EventResponse")
                .path("properties")
                .path("details")
                .path("$ref")
                .asString("");
        JsonNode details = docs.path("components").path("schemas").path(ref.substring(ref.lastIndexOf('/') + 1));
        JsonNode property = details.path("properties").path(field);

        assertThat(types(property)).as("%s → %s", ref, property).containsExactlyInAnyOrder(type, "null");
    }

    @Test
    @DisplayName("지운 댓글의 author는 문서에서 null을 허용한다(10 §4)")
    void documentsNullableCommentAuthor() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode property = docs.path("components")
                .path("schemas")
                .path("CommentResponse")
                .path("properties")
                .path("author");

        assertThat(acceptsNull(docs, property))
                .as("%s → %s", property, docs.path("components").path("schemas").path("Author"))
                .isTrue();
    }

    @ParameterizedTest(name = "{0}.{1}")
    @CsvSource({
        "CommentResponse, id",
        "CommentResponse, isMine",
        "CommentResponse, isDeleted",
        "CommentResponse, createdAt",
        "CommentSliceResponse, items",
        "Author, role",
        "Author, isEventOwner"
    })
    @DisplayName("null이 될 수 없는 댓글 응답 필드의 스키마에는 null을 적지 않는다(10 §4·§5)")
    void doesNotDocumentNullForNonNullableCommentFields(String schemaName, String field) throws Exception {
        JsonNode property = schema(schemaName).path("properties").path(field);

        assertThat(types(property)).as(property.toString()).isNotEmpty().doesNotContain("null");
    }

    /**
     * 이 속성 자리에 null을 넣을 수 있는지. {@code $ref}가 있으면 가리키는 스키마도 null을 받아야 한다. JSON Schema는 {@code
     * $ref}와 옆의 {@code type}을 함께 검사하기 때문이다.
     */
    private static boolean acceptsNull(JsonNode docs, JsonNode property) {
        String ref = property.path("$ref").asString("");
        if (ref.isEmpty()) {
            for (String combinator : List.of("anyOf", "oneOf")) {
                for (JsonNode branch : property.path(combinator)) {
                    if (acceptsNull(docs, branch)) {
                        return true;
                    }
                }
            }
            return typeNames(property).contains("null");
        }
        JsonNode target = docs.path("components").path("schemas").path(ref.substring(ref.lastIndexOf('/') + 1));
        boolean siblingAccepts = !property.has("type") || typeNames(property).contains("null");
        return siblingAccepts && acceptsNull(docs, target);
    }

    @Test
    @DisplayName("행사 본문의 장르 배열 원소에 허용 값을 적는다")
    void documentsAllowedValuesOfGenres() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode items = docs.path("components")
                .path("schemas")
                .path("EventRequest")
                .path("properties")
                .path("genres")
                .path("items");

        assertThat(enumValues(docs, items)).as(items.toString()).isEqualTo(names(Genre.class));
    }

    @Test
    @DisplayName("내 행사 목록의 period에 허용 값을, page·size에 정수를 적는다")
    void documentsMyEventsQueryParameters() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode operation = docs.path("paths").path("/api/v1/me/events").path("get");
        JsonNode period = parameter(operation, "period").path("schema");

        assertThat(enumValues(docs, period)).as(period.toString()).isEqualTo(names(EventPeriod.class));
        assertThat(type(parameter(operation, "page").path("schema"))).isEqualTo("integer");
        assertThat(type(parameter(operation, "size").path("schema"))).isEqualTo("integer");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"/api/v1/events/{eventId}/comments", "/api/v1/comments/{commentId}/replies"})
    @DisplayName("댓글 두 목록의 size를 1~100, 기본 20인 정수로 적는다(10 §5)")
    void documentsCommentPageSize(String path) throws Exception {
        JsonNode size = parameter(operation("get", path), "size").path("schema");

        assertThat(type(size)).as(size.toString()).isEqualTo("integer");
        assertThat(size.path("minimum").asInt(-1)).as(size.toString()).isEqualTo(1);
        assertThat(size.path("maximum").asInt(-1)).as(size.toString()).isEqualTo(100);
        assertThat(size.path("default").isNumber()).as(size.toString()).isTrue();
        assertThat(size.path("default").asInt(-1)).as(size.toString()).isEqualTo(20);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', textBlock = """
        post   | /api/v1/events
        put    | /api/v1/me/event-partner-profile
        delete | /api/v1/me/external-accounts/{externalAccountId}
        post   | /api/v1/events/{eventId}/recommendations
        get    | /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url
        post   | /api/v1/instant-recommendations
        get    | /api/v1/instant-recommendations/music/{musicId}/audio-url
        post   | /api/v1/board-posts
        put    | /api/v1/board-posts/{postId}
        delete | /api/v1/board-posts/{postId}
        put    | /api/v1/me/saved-artists/{artistId}
        delete | /api/v1/me/saved-artists/{artistId}
        post   | /api/v1/me/performance-video-links
        delete | /api/v1/me/performance-video-links/{performanceVideoLinkId}
        post   | /api/v1/events/{eventId}/applications
        post   | /api/v1/events/{eventId}/offers
        put    | /api/v1/offers/{offerId}/cancellation
        put    | /api/v1/offers/{offerId}/rejection
        put    | /api/v1/me/evidence-verification-wishes/{verificationType}
        delete | /api/v1/me/evidence-verification-wishes/{verificationType}
        """)
    @DisplayName("요청 한도의 429에 Retry-After 헤더를 정수로 적는다")
    void documentsRetryAfterHeaderOnTooManyRequests(String method, String path) throws Exception {
        JsonNode tooManyRequests = operation(method, path).path("responses").path("429");

        assertThat(type(tooManyRequests.path("headers").path("Retry-After").path("schema")))
                .isEqualTo("integer");
    }

    @Test
    @DisplayName("관심 아티스트 목록의 page는 0 이상·기본 0, size는 1~100·기본 20인 정수로 적는다(18 §2.1)")
    void documentsSavedArtistPageParameters() throws Exception {
        JsonNode operation = operation("get", "/api/v1/me/saved-artists");
        JsonNode page = parameter(operation, "page").path("schema");
        JsonNode size = parameter(operation, "size").path("schema");

        assertThat(type(page)).as(page.toString()).isEqualTo("integer");
        assertThat(page.path("minimum").asInt(-1)).as(page.toString()).isZero();
        assertThat(page.path("default").isNumber()).as(page.toString()).isTrue();
        assertThat(page.path("default").asInt(-1)).as(page.toString()).isZero();
        assertThat(type(size)).as(size.toString()).isEqualTo("integer");
        assertThat(size.path("minimum").asInt(-1)).as(size.toString()).isEqualTo(1);
        assertThat(size.path("maximum").asInt(-1)).as(size.toString()).isEqualTo(100);
        assertThat(size.path("default").isNumber()).as(size.toString()).isTrue();
        assertThat(size.path("default").asInt(-1)).as(size.toString()).isEqualTo(20);
    }

    @Test
    @DisplayName("관심 아티스트 항목의 name·profileImageUrl·feeMin·feeMax만 null을 허용한다(18 §2.2)")
    void documentsNullableSavedArtistCardFields() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode properties = schema("SavedArtistCard").path("properties");

        for (String field : List.of("name", "profileImageUrl", "feeMin", "feeMax")) {
            assertThat(acceptsNull(docs, properties.path(field)))
                    .as(field + " " + properties.path(field))
                    .isTrue();
        }
        for (String field : List.of("artistTypes", "genres", "regionCodes")) {
            assertThat(acceptsNull(docs, properties.path(field)))
                    .as(field + " " + properties.path(field))
                    .isFalse();
        }
    }

    @Test
    @DisplayName("관심 아티스트 항목의 trustProfile은 추천 응답(02)과 같은 스키마 컴포넌트를 참조한다(18 §2.2)")
    void documentsSavedArtistTrustProfileAsSharedComponent() throws Exception {
        Set<String> refs = new TreeSet<>();
        for (Map.Entry<String, JsonNode> schema :
                apiDocs().path("components").path("schemas").properties()) {
            JsonNode trustProfile = schema.getValue().path("properties").path("trustProfile");
            if (!trustProfile.isMissingNode()) {
                refs.add(schema.getKey().replace("SavedArtistResponse", "")
                        + trustProfile.path("$ref").asString(""));
            }
        }

        String ref = schema("SavedArtistResponse")
                .path("properties")
                .path("trustProfile")
                .path("$ref")
                .asString("");
        assertThat(ref).isNotEmpty();
        assertThat(refs).as("trustProfile을 가진 스키마들").allMatch(entry -> entry.endsWith(ref));
    }

    @Test
    @DisplayName("행사·즉시 추천 응답의 isPlaybackEnabled는 boolean이다(02 §2.0, §8.3)")
    void documentsPlaybackFlagOfRecommendations() throws Exception {
        JsonNode schemas = apiDocs().path("components").path("schemas");

        assertThat(type(schemas.path("RecommendationResponse")
                        .path("properties")
                        .path("isPlaybackEnabled")))
                .isEqualTo("boolean");
        assertThat(type(schemas.path("InstantRecommendationResponse")
                        .path("properties")
                        .path("isPlaybackEnabled")))
                .isEqualTo("boolean");
    }

    @Test
    @DisplayName("즉시 추천 곡의 playbackToken은 문자열이나 null이다(02 §8.3)")
    void documentsPlaybackTokenOfInstantRecommendationItems() throws Exception {
        JsonNode items = schema("InstantRecommendationResponse")
                .path("properties")
                .path("recommendations")
                .path("items");
        String itemSchema = items.path("$ref").asString("");
        JsonNode token = schema(itemSchema.substring(itemSchema.lastIndexOf('/') + 1))
                .path("properties")
                .path("playbackToken");

        assertThat(types(token)).as(token.toString()).containsExactlyInAnyOrder("string", "null");
    }

    @Test
    @DisplayName("행사 추천과 즉시 추천의 원소 스키마는 서로 다른 이름이고 playbackToken은 즉시 쪽에만 있다(02 §2.1, §8.3)")
    void separatesItemSchemasOfEventAndInstantRecommendations() throws Exception {
        String eventRef = itemRef("RecommendationResponse");
        String instantRef = itemRef("InstantRecommendationResponse");

        assertThat(eventRef).isNotEqualTo(instantRef);
        assertThat(instantRef).isEqualTo("InstantRecommendationItem");
        assertThat(schema(eventRef).path("properties").has("playbackToken"))
                .as("행사 추천 원소")
                .isFalse();
        assertThat(schema(instantRef).path("properties").has("playbackToken"))
                .as("즉시 추천 원소")
                .isTrue();
    }

    private String itemRef(String responseSchema) throws Exception {
        String ref = schema(responseSchema)
                .path("properties")
                .path("recommendations")
                .path("items")
                .path("$ref")
                .asString("");
        return ref.substring(ref.lastIndexOf('/') + 1);
    }

    @Test
    @DisplayName("즉시 추천 재생 주소의 Playback-Token 헤더는 필수 문자열이다(02 §8.6)")
    void documentsPlaybackTokenHeaderOfInstantAudioUrl() throws Exception {
        JsonNode token = parameter(
                operation("get", "/api/v1/instant-recommendations/music/{musicId}/audio-url"), "Playback-Token");

        assertThat(token.path("in").asString("")).isEqualTo("header");
        assertThat(token.path("required").asBoolean(false)).as(token.toString()).isTrue();
        assertThat(type(token.path("schema"))).isEqualTo("string");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"put", "delete"})
    @DisplayName("증빙 확인 희망 항목의 경로 변수 verificationType은 문자열이고 허용 값이 세 값이다(21 §10)")
    void documentsEvidenceVerificationWishPathVariable(String method) throws Exception {
        JsonNode schema = parameter(
                        operation(method, "/api/v1/me/evidence-verification-wishes/{verificationType}"),
                        "verificationType")
                .path("schema");

        assertThat(type(schema)).isEqualTo("string");
        assertThat(enumValues(apiDocs(), schema))
                .containsExactly("BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY");
    }

    @Test
    @DisplayName("증빙 확인 희망 항목 응답의 items[].verificationType은 허용 값이 세 값이다(21 §10)")
    void documentsEvidenceVerificationWishItemType() throws Exception {
        JsonNode property =
                schema("EvidenceVerificationWishItem").path("properties").path("verificationType");

        assertThat(enumValues(apiDocs(), property))
                .containsExactly("BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY");
        assertThat(schema("EvidenceVerificationWishListResponse")
                        .path("properties")
                        .path("items")
                        .path("items")
                        .path("$ref")
                        .asString(""))
                .endsWith("/EvidenceVerificationWishItem");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"OfferResponse", "EventOfferResponse", "MyOfferResponse"})
    @DisplayName("섭외 건의 message·closedAt은 null을 허용하고 createdAt은 허용하지 않는다(22 §2.4)")
    void documentsNullableOfferFields(String schemaName) throws Exception {
        JsonNode properties = schema(schemaName).path("properties");

        assertThat(types(properties.path("message"))).containsExactlyInAnyOrder("string", "null");
        assertThat(types(properties.path("closedAt"))).containsExactlyInAnyOrder("string", "null");
        assertThat(allowsNull(properties.path("createdAt"))).isFalse();
    }

    @Test
    @DisplayName("내 섭외 목록의 행사 요약은 venue와 details가 null을 허용한다(22 §3.2)")
    void documentsNullableOfferEventSummaryFields() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode properties = schema("EventSummary").path("properties");

        assertThat(types(properties.path("venue"))).containsExactlyInAnyOrder("string", "null");
        assertThat(acceptsNull(docs, properties.path("details")))
                .as(properties.path("details").toString())
                .isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"/api/v1/events/{eventId}/offers", "/api/v1/me/offers"})
    @DisplayName("섭외 목록의 page는 0 이상·기본 0, size는 1~100·기본 20인 정수로 적는다(22 §3)")
    void documentsOfferListPageParameters(String path) throws Exception {
        JsonNode operation = operation("get", path);
        JsonNode page = parameter(operation, "page").path("schema");
        JsonNode size = parameter(operation, "size").path("schema");

        assertThat(type(page)).as(page.toString()).isEqualTo("integer");
        assertThat(page.path("minimum").asInt(-1)).as(page.toString()).isZero();
        assertThat(page.path("default").asInt(-1)).as(page.toString()).isZero();
        assertThat(type(size)).as(size.toString()).isEqualTo("integer");
        assertThat(size.path("minimum").asInt(-1)).as(size.toString()).isEqualTo(1);
        assertThat(size.path("maximum").asInt(-1)).as(size.toString()).isEqualTo(100);
        assertThat(size.path("default").asInt(-1)).as(size.toString()).isEqualTo(20);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"/api/v1/events/{eventId}/offers", "/api/v1/me/offers"})
    @DisplayName("섭외 목록의 initiator는 ARTIST·EVENT_PARTNER만 허용 값으로 적는다(22 §3)")
    void documentsOfferListInitiatorParameter(String path) throws Exception {
        JsonNode docs = apiDocs();
        JsonNode initiator = parameter(docs.path("paths").path(path).path("get"), "initiator")
                .path("schema");

        assertThat(enumValues(docs, initiator)).as(initiator.toString()).containsExactly("ARTIST", "EVENT_PARTNER");
    }

    @Test
    @DisplayName("내 섭외 목록의 eventId는 UUID 문자열로 적는다(22 §3.2)")
    void documentsMyOffersEventIdParameter() throws Exception {
        JsonNode eventId =
                parameter(operation("get", "/api/v1/me/offers"), "eventId").path("schema");

        assertThat(type(eventId)).as(eventId.toString()).isEqualTo("string");
        assertThat(eventId.path("format").asString("")).as(eventId.toString()).isEqualTo("uuid");
    }

    @Test
    @DisplayName("AI 추천 설정 응답의 consent는 Consent 객체 또는 null이다(13 §3)")
    void documentsNullableAiRecommendationConsent() throws Exception {
        JsonNode docs = apiDocs();
        JsonNode property = docs.path("components")
                .path("schemas")
                .path("AiRecommendationResponse")
                .path("properties")
                .path("consent");

        assertThat(acceptsNull(docs, property))
                .as("%s → %s", property, docs.path("components").path("schemas").path("Consent"))
                .isTrue();
        assertThat(property.path("oneOf").findValuesAsString("$ref")).containsExactly("#/components/schemas/Consent");
    }
}
