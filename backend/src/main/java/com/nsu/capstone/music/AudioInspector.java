package com.nsu.capstone.music;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;

/** 받은 파일이 지원하는 음원인지 판별하고 길이를 잰다. 지금은 MP3만 받는다. */
@RequiredArgsConstructor
class AudioInspector {

    private final Mp3FrameMeter mp3Meter;

    /** 받는 음원이 아니면 비어 있다. */
    Optional<AudioFacts> inspect(IncomingFile file) throws IOException {
        if (!"audio/mpeg".equals(FileSignature.mediaType(file)) && !startsLayer3Frame(file)) {
            return Optional.empty();
        }
        try (InputStream audio = file.content().getInputStream()) {
            OptionalLong duration = mp3Meter.measure(audio);
            return duration.isPresent()
                    ? Optional.of(new AudioFacts(AudioFormat.MP3, duration.getAsLong()))
                    : Optional.empty();
        }
    }

    /** Tika의 audio/mpeg 시그니처는 CRC가 있는 MPEG-2.5(FF E2)를 빠뜨린다. */
    private static boolean startsLayer3Frame(IncomingFile file) throws IOException {
        try (InputStream audio = file.content().getInputStream()) {
            return Mp3FrameMeter.startsLayer3Frame(audio.readNBytes(2));
        }
    }
}
