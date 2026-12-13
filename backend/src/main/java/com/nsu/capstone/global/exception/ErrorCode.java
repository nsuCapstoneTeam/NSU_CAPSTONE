package com.nsu.capstone.global.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    TOO_MANY_REQUESTS("TOO_MANY_REQUESTS", HttpStatus.TOO_MANY_REQUESTS, "요청 한도를 초과했습니다."),
    RATE_LIMIT_UNAVAILABLE("RATE_LIMIT_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "요청 한도를 확인할 수 없습니다."),
    SERVER_BUSY("SERVER_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "지금은 요청을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    VALIDATION_ERROR("VALIDATION_ERROR", HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),
    EMAIL_ALREADY_EXISTS("EMAIL_ALREADY_EXISTS", HttpStatus.CONFLICT, "이미 가입된 이메일입니다. 기존 로그인 방식을 사용해 주세요."),
    SIGNUP_SESSION_INVALID("SIGNUP_SESSION_INVALID", HttpStatus.BAD_REQUEST, "유효하지 않은 가입 세션입니다."),
    EMAIL_VERIFICATION_REQUIRED("EMAIL_VERIFICATION_REQUIRED", HttpStatus.BAD_REQUEST, "이메일 인증이 필요합니다."),
    PHONE_VERIFICATION_REQUIRED("PHONE_VERIFICATION_REQUIRED", HttpStatus.BAD_REQUEST, "휴대폰 인증이 필요합니다."),
    REQUIRED_TERMS_AGREEMENT_REQUIRED("REQUIRED_TERMS_AGREEMENT_REQUIRED", HttpStatus.BAD_REQUEST, "필수 약관 동의가 필요합니다."),
    ADULT_CONFIRMATION_REQUIRED("ADULT_CONFIRMATION_REQUIRED", HttpStatus.BAD_REQUEST, "만 18세 이상 확인이 필요합니다."),
    VERIFICATION_CODE_INVALID("VERIFICATION_CODE_INVALID", HttpStatus.BAD_REQUEST, "인증 코드가 올바르지 않습니다."),
    VERIFICATION_CODE_EXPIRED("VERIFICATION_CODE_EXPIRED", HttpStatus.BAD_REQUEST, "인증 코드가 만료되었습니다."),
    VERIFICATION_REQUEST_LIMIT_EXCEEDED(
            "VERIFICATION_REQUEST_LIMIT_EXCEEDED", HttpStatus.TOO_MANY_REQUESTS, "인증 코드 재요청 제한 시간을 확인해 주세요."),
    VERIFICATION_ATTEMPT_LIMIT_EXCEEDED(
            "VERIFICATION_ATTEMPT_LIMIT_EXCEEDED", HttpStatus.TOO_MANY_REQUESTS, "인증 코드 확인 가능 횟수를 초과했습니다."),
    VERIFICATION_DELIVERY_FAILED("VERIFICATION_DELIVERY_FAILED", HttpStatus.SERVICE_UNAVAILABLE, "인증 코드를 발송할 수 없습니다."),
    TERMS_AGREEMENT_INVALID("TERMS_AGREEMENT_INVALID", HttpStatus.BAD_REQUEST, "약관 동의 정보가 올바르지 않습니다."),
    REQUIRED_TERMS_NOT_AGREED("REQUIRED_TERMS_NOT_AGREED", HttpStatus.BAD_REQUEST, "모든 필수 약관에 동의해야 합니다."),
    ADULT_CONFIRMATION_EVIDENCE_INVALID(
            "ADULT_CONFIRMATION_EVIDENCE_INVALID", HttpStatus.BAD_REQUEST, "성인 확인 근거가 올바르지 않습니다."),
    ADULT_REQUIREMENT_NOT_MET("ADULT_REQUIREMENT_NOT_MET", HttpStatus.BAD_REQUEST, "만 18세 이상만 가입할 수 있습니다."),
    INVALID_LOGIN_CREDENTIALS("INVALID_LOGIN_CREDENTIALS", HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    AUTHENTICATION_REQUIRED("AUTHENTICATION_REQUIRED", HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    REFRESH_TOKEN_INVALID("REFRESH_TOKEN_INVALID", HttpStatus.UNAUTHORIZED, "로그인이 만료되었거나 로그아웃되었습니다. 다시 로그인해 주세요."),
    WITHDRAWAL_PASSWORD_INVALID("WITHDRAWAL_PASSWORD_INVALID", HttpStatus.BAD_REQUEST, "비밀번호가 올바르지 않습니다."),
    WITHDRAWAL_METHOD_MISMATCH("WITHDRAWAL_METHOD_MISMATCH", HttpStatus.CONFLICT, "이 계정에서 쓸 수 없는 본인 확인 방법입니다."),
    WITHDRAWAL_BUSY("WITHDRAWAL_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "탈퇴를 처리하지 못했습니다. 잠시 뒤 다시 시도해 주세요."),
    ACCESS_DENIED("ACCESS_DENIED", HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
    DEMO_WRITE_NOT_ALLOWED("DEMO_WRITE_NOT_ALLOWED", HttpStatus.FORBIDDEN, "시연 서버에서는 허용된 계정만 데이터를 바꿀 수 있습니다."),
    OAUTH_AUTHENTICATION_FAILED("OAUTH_AUTHENTICATION_FAILED", HttpStatus.UNAUTHORIZED, "OAuth 인증에 실패했습니다."),
    OAUTH_PROVIDER_UNAVAILABLE(
            "OAUTH_PROVIDER_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "OAuth Provider에 연결할 수 없습니다."),
    OAUTH_RESULT_INVALID("OAUTH_RESULT_INVALID", HttpStatus.BAD_REQUEST, "유효하지 않은 OAuth 결과입니다."),
    OAUTH_ACCOUNT_ALREADY_EXISTS(
            "OAUTH_ACCOUNT_ALREADY_EXISTS", HttpStatus.CONFLICT, "이미 가입된 OAuth 계정입니다. 기존 OAuth 로그인을 사용해 주세요."),
    OAUTH_SIGNUP_IN_PROGRESS("OAUTH_SIGNUP_IN_PROGRESS", HttpStatus.CONFLICT, "OAuth 가입이 처리 중입니다. 잠시 후 다시 시도해 주세요."),
    INVALID_EVENT_ID("INVALID_EVENT_ID", HttpStatus.BAD_REQUEST, "행사 식별자 형식이 올바르지 않습니다."),
    EVENT_START_IN_PAST("EVENT_START_IN_PAST", HttpStatus.BAD_REQUEST, "행사 시작 시각은 지금보다 뒤여야 합니다."),
    EVENT_NOT_FOUND("EVENT_NOT_FOUND", HttpStatus.NOT_FOUND, "행사를 찾을 수 없습니다."),
    INVALID_COMMENT_ID("INVALID_COMMENT_ID", HttpStatus.BAD_REQUEST, "댓글 식별자 형식이 올바르지 않습니다."),
    COMMENT_NOT_FOUND("COMMENT_NOT_FOUND", HttpStatus.NOT_FOUND, "댓글을 찾을 수 없습니다."),
    COMMENT_NOT_REPLYABLE("COMMENT_NOT_REPLYABLE", HttpStatus.CONFLICT, "이 댓글에는 답글을 달 수 없습니다."),
    PROFILE_REQUIRED("PROFILE_REQUIRED", HttpStatus.FORBIDDEN, "프로필을 먼저 등록해 주세요."),
    IDENTITY_VERIFICATION_REQUIRED("IDENTITY_VERIFICATION_REQUIRED", HttpStatus.FORBIDDEN, "실명 본인확인이 필요합니다."),
    COMMENT_BUSY("COMMENT_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "댓글을 처리하는 중이라 잠시 뒤에 확인해 주세요."),
    INVALID_BOARD_POST_ID("INVALID_BOARD_POST_ID", HttpStatus.BAD_REQUEST, "게시글 식별자 형식이 올바르지 않습니다."),
    BOARD_POST_NOT_FOUND("BOARD_POST_NOT_FOUND", HttpStatus.NOT_FOUND, "게시글을 찾을 수 없습니다."),
    BOARD_POST_BUSY("BOARD_POST_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "게시글을 처리하는 중이라 잠시 뒤에 확인해 주세요."),
    EVENT_ALREADY_STARTED("EVENT_ALREADY_STARTED", HttpStatus.CONFLICT, "이미 시작한 행사는 바꿀 수 없습니다."),
    EVENT_CANCELLED("EVENT_CANCELLED", HttpStatus.CONFLICT, "취소한 행사는 바꿀 수 없습니다."),
    EVENT_CHANGED("EVENT_CHANGED", HttpStatus.CONFLICT, "다른 곳에서 행사가 바뀌었습니다. 행사를 다시 불러와 주세요."),
    EVENT_SEARCH_UNAVAILABLE("EVENT_SEARCH_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 행사 찾기를 쓸 수 없습니다."),
    IDEMPOTENCY_KEY_REUSED("IDEMPOTENCY_KEY_REUSED", HttpStatus.UNPROCESSABLE_ENTITY, "같은 멱등 키로 다른 내용의 등록을 보냈습니다."),
    EVENT_REGISTRATION_UNAVAILABLE(
            "EVENT_REGISTRATION_UNAVAILABLE",
            HttpStatus.SERVICE_UNAVAILABLE,
            "행사 등록을 처리할 수 없습니다. 잠시 후 같은 요청을 다시 보내 주세요."),
    INVALID_ARTIST_ID("INVALID_ARTIST_ID", HttpStatus.BAD_REQUEST, "아티스트 ID 형식이 올바르지 않습니다."),
    ARTIST_NOT_FOUND("ARTIST_NOT_FOUND", HttpStatus.NOT_FOUND, "아티스트를 찾을 수 없습니다."),
    // 외부 계정 연결(API 06 §10)
    INVALID_EXTERNAL_ACCOUNT_ID("INVALID_EXTERNAL_ACCOUNT_ID", HttpStatus.BAD_REQUEST, "외부 계정 ID 형식이 올바르지 않습니다."),
    EXTERNAL_ACCOUNT_AUTHORIZATION_INVALID(
            "EXTERNAL_ACCOUNT_AUTHORIZATION_INVALID",
            HttpStatus.BAD_REQUEST,
            "연결 요청이 만료되었거나 올바르지 않습니다. 처음부터 다시 연결해 주세요."),
    EXTERNAL_ACCOUNT_URL_INVALID(
            "EXTERNAL_ACCOUNT_URL_INVALID", HttpStatus.BAD_REQUEST, "Spotify 아티스트 주소 형식이 올바르지 않습니다."),
    EXTERNAL_ACCOUNT_WORK_NOT_CANDIDATE(
            "EXTERNAL_ACCOUNT_WORK_NOT_CANDIDATE", HttpStatus.BAD_REQUEST, "고를 수 없는 영상이 들어 있습니다."),
    EXTERNAL_ACCOUNT_NOT_FOUND("EXTERNAL_ACCOUNT_NOT_FOUND", HttpStatus.NOT_FOUND, "연결한 외부 계정을 찾을 수 없습니다."),
    EXTERNAL_ACCOUNT_CONNECTION_CHANGED(
            "EXTERNAL_ACCOUNT_CONNECTION_CHANGED", HttpStatus.CONFLICT, "다른 곳에서 외부 계정 연결이 바뀌었습니다. 목록을 다시 확인해 주세요."),
    EXTERNAL_ACCOUNT_ALREADY_LINKED("EXTERNAL_ACCOUNT_ALREADY_LINKED", HttpStatus.CONFLICT, "이미 다른 아티스트가 연결한 계정입니다."),
    EXTERNAL_ACCOUNT_WORKS_NOT_SUPPORTED(
            "EXTERNAL_ACCOUNT_WORKS_NOT_SUPPORTED", HttpStatus.CONFLICT, "이 플랫폼은 작업물을 고르지 않습니다."),
    YOUTUBE_CHANNEL_NOT_FOUND(
            "YOUTUBE_CHANNEL_NOT_FOUND", HttpStatus.UNPROCESSABLE_ENTITY, "이 Google 계정에서 공개 YouTube 채널을 찾을 수 없습니다."),
    SPOTIFY_ARTIST_NOT_FOUND(
            "SPOTIFY_ARTIST_NOT_FOUND", HttpStatus.UNPROCESSABLE_ENTITY, "Spotify에서 그 아티스트를 찾을 수 없습니다."),
    EXTERNAL_PROVIDER_UNAVAILABLE(
            "EXTERNAL_PROVIDER_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "외부 플랫폼이 응답하지 않습니다. 잠시 후 다시 시도해 주세요."),
    EXTERNAL_PROVIDER_DISABLED(
            "EXTERNAL_PROVIDER_DISABLED", HttpStatus.SERVICE_UNAVAILABLE, "이 플랫폼 연결은 아직 사용할 수 없습니다."),
    EXTERNAL_ACCOUNT_BUSY(
            "EXTERNAL_ACCOUNT_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    // 실명 본인확인(API 08 §4)
    INVALID_IDENTITY_VERIFICATION_ID(
            "INVALID_IDENTITY_VERIFICATION_ID", HttpStatus.BAD_REQUEST, "본인확인 시도 ID 형식이 올바르지 않습니다."),
    IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND(
            "IDENTITY_VERIFICATION_ATTEMPT_NOT_FOUND", HttpStatus.NOT_FOUND, "본인확인 시도를 찾을 수 없습니다."),
    IDENTITY_ALREADY_VERIFIED("IDENTITY_ALREADY_VERIFIED", HttpStatus.CONFLICT, "이미 실명 본인확인을 마쳤습니다."),
    IDENTITY_VERIFICATION_ATTEMPT_EXPIRED(
            "IDENTITY_VERIFICATION_ATTEMPT_EXPIRED", HttpStatus.CONFLICT, "본인확인 시간이 지났습니다. 처음부터 다시 시작해 주세요."),
    IDENTITY_VERIFICATION_NOT_COMPLETED(
            "IDENTITY_VERIFICATION_NOT_COMPLETED",
            HttpStatus.CONFLICT,
            "본인확인이 아직 끝나지 않았습니다. 창에서 마쳤다면 잠시 뒤 다시 확인해 주세요."),
    IDENTITY_VERIFICATION_FAILED(
            "IDENTITY_VERIFICATION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY, "본인확인에 실패했습니다. 처음부터 다시 시작해 주세요."),
    IDENTITY_VERIFICATION_REJECTED(
            "IDENTITY_VERIFICATION_REJECTED", HttpStatus.UNPROCESSABLE_ENTITY, "지금은 본인확인을 받을 수 없습니다."),
    IDENTITY_VERIFICATION_UNAVAILABLE(
            "IDENTITY_VERIFICATION_UNAVAILABLE",
            HttpStatus.SERVICE_UNAVAILABLE,
            "본인확인 서비스에 연결할 수 없습니다. 잠시 뒤 같은 요청을 다시 보내 주세요."),
    ARTIST_PROFILE_BUSY("ARTIST_PROFILE_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    INVALID_ARTIST_SCHEDULE_ID("INVALID_ARTIST_SCHEDULE_ID", HttpStatus.BAD_REQUEST, "일정 ID 형식이 올바르지 않습니다."),
    ARTIST_SCHEDULE_NOT_FOUND("ARTIST_SCHEDULE_NOT_FOUND", HttpStatus.NOT_FOUND, "일정을 찾을 수 없습니다."),
    ARTIST_SCHEDULE_OVERLAP("ARTIST_SCHEDULE_OVERLAP", HttpStatus.CONFLICT, "다른 일정과 시간이 겹칩니다."),
    ARTIST_SCHEDULE_DAILY_LIMIT_EXCEEDED(
            "ARTIST_SCHEDULE_DAILY_LIMIT_EXCEEDED", HttpStatus.CONFLICT, "하루에 시작할 수 있는 일정 수를 넘었습니다."),
    ARTIST_SCHEDULE_BUSY("ARTIST_SCHEDULE_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),

    // Performance Video Link (17 공연 영상 링크 API §4)
    INVALID_PERFORMANCE_VIDEO_LINK_ID(
            "INVALID_PERFORMANCE_VIDEO_LINK_ID", HttpStatus.BAD_REQUEST, "공연 영상 링크 ID 형식이 올바르지 않습니다."),
    PERFORMANCE_VIDEO_LINK_URL_INVALID(
            "PERFORMANCE_VIDEO_LINK_URL_INVALID", HttpStatus.BAD_REQUEST, "YouTube 또는 Vimeo 영상 주소를 입력해 주세요."),
    PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS(
            "PERFORMANCE_VIDEO_LINK_ALREADY_EXISTS", HttpStatus.CONFLICT, "이미 등록한 영상입니다."),
    PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED(
            "PERFORMANCE_VIDEO_LINK_LIMIT_EXCEEDED", HttpStatus.CONFLICT, "영상은 10개까지 등록할 수 있습니다."),
    PERFORMANCE_VIDEO_LINK_BUSY(
            "PERFORMANCE_VIDEO_LINK_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    // 추천 생성(API 02 §5). 응답 문구는 고정이고 AI 서버의 원문을 담지 않는다
    RECOMMENDATION_UNAVAILABLE(
            "RECOMMENDATION_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 추천을 만들 수 없습니다. 잠시 후 다시 시도해 주세요."),
    RECOMMENDATION_TIMEOUT(
            "RECOMMENDATION_TIMEOUT", HttpStatus.GATEWAY_TIMEOUT, "추천을 만드는 데 시간이 너무 오래 걸렸습니다. 잠시 후 다시 시도해 주세요."),
    RECOMMENDATION_IN_PROGRESS("RECOMMENDATION_IN_PROGRESS", HttpStatus.CONFLICT, "추천을 만들고 있습니다. 끝난 뒤 다시 시도해 주세요."),
    // 요청 본문 크기 상한(API 00 §12). RFC 9110 이름인 CONTENT_TOO_LARGE를 쓴다(PAYLOAD_TOO_LARGE는 옛 이름)
    REQUEST_BODY_TOO_LARGE("REQUEST_BODY_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE, "요청 본문이 허용 크기를 넘었습니다."),
    // 곡 업로드와 저작권 등록 정보 제출(API 04 §4)
    INVALID_MUSIC_ID("INVALID_MUSIC_ID", HttpStatus.BAD_REQUEST, "곡 ID 형식이 올바르지 않습니다."),
    UNSUPPORTED_AUDIO_FORMAT("UNSUPPORTED_AUDIO_FORMAT", HttpStatus.BAD_REQUEST, "지원하지 않는 음원 형식입니다. MP3 파일을 올려 주세요."),
    RIGHTS_LICENSE_REQUIRED("RIGHTS_LICENSE_REQUIRED", HttpStatus.BAD_REQUEST, "다른 권리자가 있는 곡은 이용허락서를 함께 올려 주세요."),
    COVER_MUSIC_NOT_ACCEPTED("COVER_MUSIC_NOT_ACCEPTED", HttpStatus.BAD_REQUEST, "커버곡은 아직 올릴 수 없습니다."),
    THIRD_PARTY_COMPOSITION_NOT_ACCEPTED(
            "THIRD_PARTY_COMPOSITION_NOT_ACCEPTED", HttpStatus.BAD_REQUEST, "작사·작곡·편곡을 직접 했고 그 권리를 가진 곡만 올릴 수 있습니다."),
    COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED(
            "COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED", HttpStatus.BAD_REQUEST, "신탁관리단체에 맡긴 곡은 아직 올릴 수 없습니다."),
    UNSUPPORTED_LICENSE_FORMAT(
            "UNSUPPORTED_LICENSE_FORMAT", HttpStatus.BAD_REQUEST, "이용허락서는 PDF, JPEG, PNG 파일만 올릴 수 있습니다."),
    AUDIO_DURATION_OUT_OF_RANGE("AUDIO_DURATION_OUT_OF_RANGE", HttpStatus.BAD_REQUEST, "음원 길이는 56초 이상 60초 이하여야 합니다."),
    UNSUPPORTED_CERTIFICATE_FORMAT(
            "UNSUPPORTED_CERTIFICATE_FORMAT", HttpStatus.BAD_REQUEST, "등록증은 PDF, JPEG, PNG 파일만 올릴 수 있습니다."),
    COPYRIGHT_REGISTRATION_MISMATCH("COPYRIGHT_REGISTRATION_MISMATCH", HttpStatus.BAD_REQUEST, "저작권 등록부와 일치하지 않습니다."),
    IDENTITY_NAME_UNAVAILABLE("IDENTITY_NAME_UNAVAILABLE", HttpStatus.FORBIDDEN, "본인확인 이름이 없어 저작권 등록 정보를 낼 수 없습니다."),
    MUSIC_NOT_FOUND("MUSIC_NOT_FOUND", HttpStatus.NOT_FOUND, "곡을 찾을 수 없습니다."),
    MUSIC_ALREADY_UPLOADED("MUSIC_ALREADY_UPLOADED", HttpStatus.CONFLICT, "이미 올린 곡입니다."),
    MUSIC_LIMIT_EXCEEDED("MUSIC_LIMIT_EXCEEDED", HttpStatus.CONFLICT, "곡은 3개까지 올릴 수 있습니다."),
    SAVED_ARTIST_BUSY("SAVED_ARTIST_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    EVIDENCE_VERIFICATION_WISH_BUSY(
            "EVIDENCE_VERIFICATION_WISH_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    INVALID_VERIFICATION_TYPE("INVALID_VERIFICATION_TYPE", HttpStatus.BAD_REQUEST, "증빙 확인 항목 값이 올바르지 않습니다."),
    SAVED_ARTIST_LIMIT_EXCEEDED("SAVED_ARTIST_LIMIT_EXCEEDED", HttpStatus.CONFLICT, "관심 아티스트는 100명까지 저장할 수 있습니다."),
    // 지원·섭외 요청(API 22 §8)
    INVALID_OFFER_ID("INVALID_OFFER_ID", HttpStatus.BAD_REQUEST, "섭외 건 식별자 형식이 올바르지 않습니다."),
    OFFER_NOT_FOUND("OFFER_NOT_FOUND", HttpStatus.NOT_FOUND, "섭외 건을 찾을 수 없습니다."),
    OFFER_ALREADY_EXISTS("OFFER_ALREADY_EXISTS", HttpStatus.CONFLICT, "이 행사와 아티스트 사이에 진행 중인 지원이나 섭외 요청이 있습니다."),
    OFFER_REJECTED("OFFER_REJECTED", HttpStatus.CONFLICT, "상대가 거절한 요청은 다시 보낼 수 없습니다."),
    OFFER_ALREADY_CLOSED("OFFER_ALREADY_CLOSED", HttpStatus.CONFLICT, "이미 취소되었거나 거절된 요청입니다."),
    EVENT_HAS_OFFERS("EVENT_HAS_OFFERS", HttpStatus.CONFLICT, "지원이나 섭외 요청 기록이 있는 행사는 삭제할 수 없습니다."),
    OFFER_BUSY("OFFER_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    MUSIC_RIGHTS_SUSPENDED("MUSIC_RIGHTS_SUSPENDED", HttpStatus.CONFLICT, "권리 신고로 중단된 곡입니다."),
    MUSIC_AUDIO_REJECTED("MUSIC_AUDIO_REJECTED", HttpStatus.CONFLICT, "분석하지 못해 삭제한 파일입니다. 다시 내보낸 파일이나 다른 파일을 올려 주세요."),
    COPYRIGHT_REGISTRATION_ALREADY_USED(
            "COPYRIGHT_REGISTRATION_ALREADY_USED", HttpStatus.CONFLICT, "이미 다른 곡에 쓴 저작권 등록번호입니다."),
    CERTIFICATE_TOO_LARGE("CERTIFICATE_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE, "등록증 파일은 5MiB 이하여야 합니다."),
    LICENSE_TOO_LARGE("LICENSE_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE, "이용허락서 파일은 5MiB 이하여야 합니다."),
    COPYRIGHT_REGISTRY_UNAVAILABLE(
            "COPYRIGHT_REGISTRY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "저작권 등록부를 조회할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    MUSIC_UPLOAD_UNAVAILABLE(
            "MUSIC_UPLOAD_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 곡을 올릴 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    COPYRIGHT_REGISTRATION_BUSY(
            "COPYRIGHT_REGISTRATION_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    MUSIC_DELETE_BUSY("MUSIC_DELETE_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    // AI 추천 설정(API 13 §4)
    AI_RECOMMENDATION_BUSY(
            "AI_RECOMMENDATION_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요."),
    AI_RECOMMENDATION_STATE_CHANGED(
            "AI_RECOMMENDATION_STATE_CHANGED", HttpStatus.CONFLICT, "다른 곳에서 AI 추천 설정이 바뀌었습니다. 상태를 다시 확인해 주세요."),
    INVALID_RECOMMENDATION_ID("INVALID_RECOMMENDATION_ID", HttpStatus.BAD_REQUEST, "추천 결과 ID 형식이 올바르지 않습니다."),
    RECOMMENDATION_NOT_FOUND("RECOMMENDATION_NOT_FOUND", HttpStatus.NOT_FOUND, "추천 결과를 찾을 수 없습니다."),
    RECOMMENDATION_OUTDATED("RECOMMENDATION_OUTDATED", HttpStatus.CONFLICT, "더 최근 추천 결과가 있습니다. 목록을 새로 불러와 주세요."),
    INSTANT_RECOMMENDATION_EXPIRED(
            "INSTANT_RECOMMENDATION_EXPIRED", HttpStatus.CONFLICT, "검색 결과가 만료되었습니다. 다시 검색해 주세요."),
    PLAYBACK_UNAVAILABLE("PLAYBACK_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 곡을 재생할 수 없습니다."),
    // 프로필 이미지(API 16 §4)
    UNSUPPORTED_PROFILE_IMAGE_FORMAT(
            "UNSUPPORTED_PROFILE_IMAGE_FORMAT", HttpStatus.BAD_REQUEST, "읽을 수 있는 JPEG·PNG 이미지만 올릴 수 있습니다."),
    PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE(
            "PROFILE_IMAGE_DIMENSIONS_OUT_OF_RANGE",
            HttpStatus.BAD_REQUEST,
            "이미지가 너무 큽니다. 긴 변 8,192px, 5천만 화소 이하로 줄여 올려 주세요."),
    PROFILE_IMAGE_UNAVAILABLE(
            "PROFILE_IMAGE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 프로필 이미지를 저장할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    PROFILE_IMAGE_BUSY("PROFILE_IMAGE_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "이미지를 처리하는 요청이 많습니다. 잠시 뒤 다시 시도해 주세요."),
    // 행사 무대 도면(API 20 §6)
    UNSUPPORTED_STAGE_PLAN_FORMAT(
            "UNSUPPORTED_STAGE_PLAN_FORMAT", HttpStatus.BAD_REQUEST, "읽을 수 있는 JPEG·PNG 이미지만 올릴 수 있습니다."),
    STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE(
            "STAGE_PLAN_DIMENSIONS_OUT_OF_RANGE",
            HttpStatus.BAD_REQUEST,
            "이미지가 너무 큽니다. 긴 변 8,192px, 5천만 화소 이하로 줄여 올려 주세요."),
    STAGE_PLAN_UNAVAILABLE(
            "STAGE_PLAN_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "지금은 무대 도면을 저장할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    STAGE_PLAN_BUSY("STAGE_PLAN_BUSY", HttpStatus.SERVICE_UNAVAILABLE, "이미지를 처리하는 요청이 많습니다. 잠시 뒤 다시 시도해 주세요."),
    INTERNAL_SERVER_ERROR("INTERNAL_SERVER_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다.");

    private final String code;
    private final HttpStatus httpStatus;
    private final String message;

    ErrorCode(String code, HttpStatus httpStatus, String message) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.message = message;
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getMessage() {
        return message;
    }
}
