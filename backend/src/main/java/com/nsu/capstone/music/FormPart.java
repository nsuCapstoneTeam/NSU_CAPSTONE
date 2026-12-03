package com.nsu.capstone.music;

/** multipart 파트 하나. 파일 이름과 파트의 Content-Type은 담지 않는다(04 §2.1). */
sealed interface FormPart {

    String name();

    record Text(String name, String value) implements FormPart {}

    record Attachment(String name, IncomingFile content) implements FormPart {}
}
