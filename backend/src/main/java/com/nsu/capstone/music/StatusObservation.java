package com.nsu.capstone.music;

import java.util.Optional;

/** profile을 지정한 상태 GET 한 번에서 본 것(ADR music_upload/06 §8) */
sealed interface StatusObservation {

    record Ready(Optional<Sha256> sourceSha) implements StatusObservation {}

    record Processing() implements StatusObservation {}

    /** {@code failed} + {@code failure.kind=input} + {@code retryable=false} */
    record InputRejected(Optional<Sha256> sourceSha, AiErrorFacts facts) implements StatusObservation {}

    record FailedRetryable() implements StatusObservation {}

    /** 입력이 아닌 {@code failed} + {@code retryable=false} */
    record FailedFinal(Optional<Sha256> sourceSha) implements StatusObservation {}

    /** {@code deleted} */
    record Tombstoned() implements StatusObservation {}

    record NotRegistered() implements StatusObservation {}

    record SetupFault(AttemptResult.SetupAlert label) implements StatusObservation {}

    /** 전송 실패, {@code 5xx}, 깨진 본문 */
    record Unknown() implements StatusObservation {}
}
