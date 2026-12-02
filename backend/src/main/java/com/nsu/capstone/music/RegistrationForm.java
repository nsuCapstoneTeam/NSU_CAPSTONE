package com.nsu.capstone.music;

import java.util.List;

/** 저작권 등록 정보 제출의 파트를 값으로 바꾼 것(04 §3.1) */
record RegistrationForm(RegistrationNumber number, IncomingFile certificate) {

    static RegistrationForm parse(List<FormPart> parts) {
        String number = null;
        IncomingFile certificate = null;
        for (FormPart part : parts) {
            switch (part) {
                case FormPart.Text text -> number = text.value();
                case FormPart.Attachment attachment -> certificate = attachment.content();
            }
        }
        return new RegistrationForm(RegistrationNumber.of(number), certificate);
    }
}
