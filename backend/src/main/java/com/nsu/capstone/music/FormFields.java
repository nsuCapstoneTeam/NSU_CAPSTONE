package com.nsu.capstone.music;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 계약에 있는 파트만 정해진 종류로 받아 이름으로 모은 것(04 §2.1·§3.1). 어긋나면 VALIDATION_ERROR다. */
record FormFields(Map<String, String> texts, Map<String, List<IncomingFile>> attachments) {

    static FormFields collect(List<FormPart> parts, Set<String> textNames, Set<String> fileNames) {
        Map<String, String> texts = new HashMap<>();
        Map<String, List<IncomingFile>> attachments = new HashMap<>();
        for (FormPart part : parts) {
            switch (part) {
                case FormPart.Text text -> {
                    if (!textNames.contains(text.name()) || texts.putIfAbsent(text.name(), text.value()) != null) {
                        throw invalid();
                    }
                }
                case FormPart.Attachment attachment -> {
                    if (!fileNames.contains(attachment.name())) {
                        throw invalid();
                    }
                    attachments
                            .computeIfAbsent(attachment.name(), name -> new ArrayList<>())
                            .add(attachment.content());
                }
            }
        }
        return new FormFields(texts, attachments);
    }

    /** 한 번 와야 하는 문자 파트 */
    String text(String name) {
        String value = texts.get(name);
        if (value == null) {
            throw invalid();
        }
        return value;
    }

    /** 정확히 한 번 와야 하는 파일 파트 */
    IncomingFile file(String name) {
        List<IncomingFile> files = files(name);
        if (files.size() != 1) {
            throw invalid();
        }
        return files.getFirst();
    }

    /** 여러 번 올 수 있는 파일 파트. 없으면 빈 목록이다. */
    List<IncomingFile> files(String name) {
        return List.copyOf(attachments.getOrDefault(name, List.of()));
    }

    static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
