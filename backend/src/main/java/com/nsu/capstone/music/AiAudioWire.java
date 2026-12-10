package com.nsu.capstone.music;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 서버 협의 019의 wire. 경로, 파트·필드 이름, HTTP 응답을 관찰로 바꾸는 일은 여기에만 둔다(ADR music_upload/06 §3·§8). AI 응답은
 * 신뢰하지 않는 입력이라 검사도 여기서만 한다.
 */
final class AiAudioWire {

    static final String PATH = "/internal/v1/audio-embeddings/{musicId}";

    static final String STATUS_PATH = PATH + "?audioRevision={audioRevision}&generationProfileSha256={profile}";

    static final String ACTIVE_PATH = PATH + "/active";

    /** 원래 파일 이름은 보내지 않는다 */
    private static final String FILE_NAME = "audio.mp3";

    private static final String REVISION = "audioRevision";

    private static final String SOURCE_SHA = "sourceSha256";

    private static final String PROFILE = "generationProfileSha256";

    private static final Pattern HEX64 = Pattern.compile("[0-9a-f]{64}");

    private static final Pattern CODE = Pattern.compile("[A-Z0-9_]{1,64}");

    private static final Pattern REASON = Pattern.compile("[a-z0-9_]{1,64}");

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private static final Pattern STATE = Pattern.compile("[a-z]{1,32}");

    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1,9}");

    private static final String INVALID_INPUT = "INVALID_AUDIO_INPUT";

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private AiAudioWire() {}

    static MultiValueMap<String, Object> registerBody(RevisionRef ref, VerifiedAudio audio) {
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add(REVISION, Long.toString(ref.audioRevision()));
        parts.add("file", new ByteArrayResource(audio.getContent()) {
            @Override
            public String getFilename() {
                return FILE_NAME;
            }
        });
        parts.add(SOURCE_SHA, audio.getSha256().hex());
        return parts;
    }

    /** 상태 조회의 쿼리와 달리 통지 본문의 {@code audioRevision}은 JSON 정수다(서버 협의 015). */
    static ActiveNotice activeBody(RevisionRef ref, Sha256 profile) {
        return new ActiveNotice(ref.audioRevision(), profile.hex());
    }

    /** {@code 404}는 AI가 아직 구현하지 않은 것, {@code 429}는 지나가는 것이라 거절로 보지 않는다(§8). */
    static AudioEmbeddingClient.NotifyOutcome notifyAnswer(int status) {
        if (status >= 200 && status < 300) {
            return AudioEmbeddingClient.NotifyOutcome.ACKNOWLEDGED;
        }
        boolean refused = status >= 400 && status < 500 && status != 404 && status != 429;
        return refused ? AudioEmbeddingClient.NotifyOutcome.REJECTED : AudioEmbeddingClient.NotifyOutcome.RETRY_LATER;
    }

    record ActiveNotice(long audioRevision, String generationProfileSha256) {}

    /** {@code body}가 비어 있으면 상한을 넘은 본문이다. */
    static RegisterObservation registerAnswer(
            RevisionRef ref, Sha256 source, int status, HttpHeaders headers, Optional<byte[]> body) {
        if (status != 200 && status != 201) {
            return refusal(status, headers, jsonObject(body).orElseGet(MAPPER::createObjectNode));
        }
        return jsonObject(body)
                .filter(root -> echoes(root, ref, source))
                .<RegisterObservation>map(root -> new RegisterObservation.Ready(sha(root, PROFILE)))
                .orElseGet(() -> new RegisterObservation.SetupFault(AttemptResult.SetupAlert.CONTRACT));
    }

    /** 이번 PUT이 처리 전에 거절됐다는 답은 {@code 4xx}다. {@code 409}는 아는 거절 code로 해석한 것만 그렇게 본다. */
    static boolean refusedUnprocessed(int status, RegisterObservation observation) {
        if (status == 409) {
            return observation instanceof RegisterObservation.Refused;
        }
        return status >= 400 && status < 500;
    }

    private static RegisterObservation refusal(int status, HttpHeaders headers, JsonNode error) {
        String code = text(error, "code", CODE).orElse(AiErrorFacts.UNKNOWN);
        if (status == 409) {
            return conflict(code, error);
        }
        if (status == 422 && code.equals(INVALID_INPUT)) {
            // retryable이 false가 아니면 계약 위반이라 곡을 지우지 않는다
            return retryable(error).equals(Optional.of(false))
                    ? new RegisterObservation.InputRejected(facts(status, code, error))
                    : new RegisterObservation.SetupFault(AttemptResult.SetupAlert.CONTRACT);
        }
        if (status == 429 || status >= 500) {
            return unavailable(status, headers, retryable(error).equals(Optional.of(true)));
        }
        if (status == 422 && code.equals("SOURCE_SHA_MISMATCH")) {
            return new RegisterObservation.SetupFault(AttemptResult.SetupAlert.SHA_MISMATCH);
        }
        return new RegisterObservation.SetupFault(setupLabel(status));
    }

    /** 초 수만 읽는다. 헤더가 없거나 다른 형식이면 0이다. */
    private static Duration retryAfter(HttpHeaders headers) {
        return Optional.ofNullable(headers.getFirst(HttpHeaders.RETRY_AFTER))
                .map(String::strip)
                .filter(value -> DELAY_SECONDS.matcher(value).matches())
                .map(value -> Duration.ofSeconds(Long.parseLong(value)))
                .orElse(Duration.ZERO);
    }

    private static RegisterObservation unavailable(int status, HttpHeaders headers, boolean retryable) {
        if (retryable) {
            RegisterObservation.Resend resend =
                    status == 503 ? RegisterObservation.Resend.CHECK_FIRST : RegisterObservation.Resend.SEND_AGAIN;
            return new RegisterObservation.Busy(resend, retryAfter(headers));
        }
        if (status == 429 || status == 503) {
            return new RegisterObservation.Busy(RegisterObservation.Resend.LATER, retryAfter(headers));
        }
        return new RegisterObservation.ServerFault(AttemptResult.SetupAlert.AI_INTERNAL);
    }

    private static AttemptResult.SetupAlert setupLabel(int status) {
        return switch (status) {
            case 400 -> AttemptResult.SetupAlert.BAD_REQUEST;
            case 401, 403 -> AttemptResult.SetupAlert.AUTH;
            case 413 -> AttemptResult.SetupAlert.TOO_LARGE;
            case 415 -> AttemptResult.SetupAlert.UNSUPPORTED_MEDIA;
            default -> AttemptResult.SetupAlert.UNKNOWN_RESPONSE;
        };
    }

    private static Optional<Boolean> retryable(JsonNode node) {
        return Optional.ofNullable(node.get("retryable"))
                .filter(JsonNode::isBoolean)
                .map(JsonNode::asBoolean);
    }

    private static AiErrorFacts facts(int status, String code, JsonNode error) {
        return new AiErrorFacts(
                status,
                code,
                text(error, "reason", REASON).orElse(AiErrorFacts.UNKNOWN),
                text(error, "requestId", REQUEST_ID).orElse(AiErrorFacts.UNKNOWN));
    }

    private static RegisterObservation conflict(String code, JsonNode error) {
        return switch (code) {
            case "AUDIO_PROCESSING" -> new RegisterObservation.Processing(sha(error, PROFILE));
            case "REVISION_SOURCE_CONFLICT" -> new RegisterObservation.Refused(AttemptResult.FailCause.SOURCE_CONFLICT);
            case "AUDIO_DELETED" -> new RegisterObservation.Refused(AttemptResult.FailCause.AI_DELETED);
            default -> new RegisterObservation.SetupFault(AttemptResult.SetupAlert.UNKNOWN_RESPONSE);
        };
    }

    /** 실패 응답에서 로그에 남길 수 있는 값 */
    static AiErrorFacts errorFacts(int status, Optional<byte[]> body) {
        JsonNode error = jsonObject(body).orElseGet(MAPPER::createObjectNode);
        return facts(status, text(error, "code", CODE).orElse(AiErrorFacts.UNKNOWN), error);
    }

    static StatusObservation statusAnswer(int status, Optional<byte[]> body) {
        if (status == 404) {
            return new StatusObservation.NotRegistered();
        }
        if (status >= 400 && status < 500) {
            return new StatusObservation.SetupFault(setupLabel(status));
        }
        if (status != 200) {
            return new StatusObservation.Unknown();
        }
        return jsonObject(body).map(AiAudioWire::state).orElseGet(StatusObservation.Unknown::new);
    }

    private static StatusObservation state(JsonNode root) {
        return switch (text(root, "state", STATE).orElse(AiErrorFacts.UNKNOWN)) {
            case "ready" -> new StatusObservation.Ready(sha(root, SOURCE_SHA));
            case "processing" -> new StatusObservation.Processing();
            case "deleted" -> new StatusObservation.Tombstoned();
            case "failed" -> failure(root);
            default -> new StatusObservation.Unknown();
        };
    }

    private static StatusObservation failure(JsonNode root) {
        Optional<Boolean> retryable = retryable(root);
        if (retryable.isEmpty()) {
            return new StatusObservation.Unknown();
        }
        if (retryable.get()) {
            return new StatusObservation.FailedRetryable();
        }
        Optional<Sha256> source = sha(root, SOURCE_SHA);
        JsonNode failure = root.path("failure");
        if (failure.path("kind").asString("").equals("input")) {
            AiErrorFacts facts = new AiErrorFacts(
                    200,
                    AiErrorFacts.UNKNOWN,
                    text(failure, "reason", REASON).orElse(AiErrorFacts.UNKNOWN),
                    text(root, "requestId", REQUEST_ID).orElse(AiErrorFacts.UNKNOWN));
            return new StatusObservation.InputRejected(source, facts);
        }
        return new StatusObservation.FailedFinal(source);
    }

    /** 019가 등록 응답 형식을 아직 정하지 않아, 본문에 있는 값만 본다. */
    private static boolean echoes(JsonNode root, RevisionRef ref, Sha256 source) {
        return absentOrString(root, "musicId", ref.musicId().toString())
                && absentOrString(root, SOURCE_SHA, source.hex())
                && absentOrString(root, "state", "ready")
                && Optional.ofNullable(root.get(REVISION))
                        .map(value -> value.isIntegralNumber()
                                && value.canConvertToLong()
                                && value.asLong() == ref.audioRevision())
                        .orElse(true);
    }

    private static boolean absentOrString(JsonNode root, String field, String expected) {
        JsonNode value = root.get(field);
        return value == null || value.isString() && value.asString().equals(expected);
    }

    /** 같은 키가 두 번 있는 객체는 어느 값인지 알 수 없어 읽지 않는다. */
    private static Optional<JsonNode> jsonObject(Optional<byte[]> body) {
        return body.flatMap(bytes -> {
            try {
                return Optional.of(MAPPER.readTree(bytes)).filter(JsonNode::isObject);
            } catch (JacksonException unreadable) {
                // 원인 예외의 메시지에는 AI가 보낸 본문 조각이 들어 있어 남기지 않는다
                return Optional.empty();
            }
        });
    }

    private static Optional<Sha256> sha(JsonNode root, String field) {
        return text(root, field, HEX64).map(Sha256::new);
    }

    /** 문자열이고 패턴에 맞는 값만 읽는다. 그 밖은 없는 값이다. */
    private static Optional<String> text(JsonNode root, String field, Pattern pattern) {
        JsonNode value = root.get(field);
        return value != null
                        && value.isString()
                        && pattern.matcher(value.asString()).matches()
                ? Optional.of(value.asString())
                : Optional.empty();
    }
}
