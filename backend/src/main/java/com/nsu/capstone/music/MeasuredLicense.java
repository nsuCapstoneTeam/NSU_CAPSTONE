package com.nsu.capstone.music;

import java.util.Optional;

/** 받은 이용허락서 하나를 다시 읽어 잰 값. 받는 서류 형식이 아니면 format이 비어 있다. */
record MeasuredLicense(IncomingFile file, Sha256 sha256, Optional<EvidenceFormat> format) {}
