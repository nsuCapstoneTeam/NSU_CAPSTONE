package com.nsu.capstone.admin.artist.application;

import java.util.List;

/** 이력 한 페이지. `items`와 `totalElements`는 같은 시점의 값이다(계약 12 §2). */
public record HistoryPage<T>(List<T> items, int page, int size, long totalElements) {

    public static <T> HistoryPage<T> of(List<T> items, HistoryWindow window, long totalElements) {
        return new HistoryPage<>(items, window.page(), window.size(), totalElements);
    }
}
