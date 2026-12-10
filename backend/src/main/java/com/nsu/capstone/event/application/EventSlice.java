package com.nsu.capstone.event.application;

import com.nsu.capstone.event.domain.Event;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 행사 찾기의 한 페이지. `nextCursor`가 null이면 더 볼 행사가 없다. */
public record EventSlice(List<Event> items, @Nullable String nextCursor) {}
