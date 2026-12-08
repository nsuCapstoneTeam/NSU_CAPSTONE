package com.nsu.capstone.board.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.board.BoardPostIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 코드의 값 목록과 길이 제한이 DB와 같다(14 게시판 API §10 "스키마"). 한쪽만 바뀌면 500이 되기 전에 여기서 실패한다. */
class BoardPostColumnIntegrationTest extends BoardPostIntegrationTestBase {

    @Test
    void BoardCategory_값과_DB_CHECK의_분류_목록이_같다() {
        String check = jdbcTemplate.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_board_posts_category'",
                String.class);

        List<String> allowed = Pattern.compile("'([A-Z_]+)'")
                .matcher(check)
                .results()
                .map(match -> match.group(1))
                .toList();

        assertThat(allowed)
                .containsExactlyInAnyOrderElementsOf(
                        Arrays.stream(BoardCategory.values()).map(Enum::name).toList());
    }

    @Test
    void 제목과_본문은_DB_열_길이까지_받고_한_글자를_넘으면_거절한다() {
        int title = columnLength("title");
        int body = columnLength("body");

        PostDraft.parse(new PostSubmission("FREE", "가".repeat(title), "가".repeat(body)));

        assertThatThrownBy(() -> PostDraft.parse(new PostSubmission("FREE", "가".repeat(title + 1), "본문")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PostDraft.parse(new PostSubmission("FREE", "제목", "가".repeat(body + 1))))
                .isInstanceOf(BusinessException.class);
    }

    private int columnLength(String column) {
        return jdbcTemplate.queryForObject(
                "SELECT character_maximum_length FROM information_schema.columns"
                        + " WHERE table_name = 'board_posts' AND column_name = ?",
                Integer.class,
                column);
    }
}
