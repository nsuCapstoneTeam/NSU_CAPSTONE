package com.nsu.capstone.board.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 작성 요청의 내용 규칙(14 게시판 API §3)과 같은 키로 다시 보낸 요청을 가리는 내용 해시(§5). */
class PostDraftTest {

    private static void assertValidationError(PostSubmission submission) {
        assertThatThrownBy(() -> PostDraft.parse(submission)).satisfies(thrown -> {
            assertThat(thrown).isInstanceOf(BusinessException.class);
            assertThat(((BusinessException) thrown).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        });
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "recruitment", "Free", "NOTICE", " FREE", "FREE "})
    void 분류가_없거나_목록_밖이거나_대소문자가_다르면_거절한다(String category) {
        assertValidationError(new PostSubmission(category, "제목", "본문"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0x00, 0x07, 0x09, 0x0a, 0x0d, 0x7f, 0x85, 0x9f, 0x2028, 0x2029})
    void 제목에_제어_문자나_줄_구분자가_있으면_앞뒤여도_지우지_않고_거절한다(int codePoint) {
        String control = Character.toString(codePoint);

        assertValidationError(new PostSubmission("FREE", "가" + control + "나", "본문"));
        assertValidationError(new PostSubmission("FREE", control + "제목", "본문"));
        assertValidationError(new PostSubmission("FREE", "제목" + control, "본문"));
    }

    @Test
    void 제목이_없거나_보이는_글자가_없거나_100자를_넘으면_거절한다() {
        String loneSurrogate = "가" + (char) 0xD83D + "나";
        String zeroWidthSpace = Character.toString(0x200b);

        for (String title :
                new String[] {null, "", "   ", zeroWidthSpace, loneSurrogate, "가".repeat(101), "😀".repeat(101)}) {
            assertValidationError(new PostSubmission("FREE", title, "본문"));
        }
    }

    /** 검색어(14 §13.4)는 제목 검사를 그대로 쓴다. 짝 없는 서로게이트는 UTF-8 쿼리로 보낼 수 없어 String으로 직접 넣는다. */
    @Test
    void 검색어로_쓰는_제목_검사는_짝_없는_서로게이트를_거절하고_앞뒤_공백을_지운다() {
        for (String term : new String[] {"가" + (char) 0xD83D + "나", "" + (char) 0xDC00, "가".repeat(101)}) {
            assertThatThrownBy(() -> PostDraft.title(term))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            thrown -> assertThat(thrown.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        }
        assertThat(PostDraft.title("  밴드\u00a0")).isEqualTo("밴드");
    }

    @Test
    void 제목_100자는_이모지여도_코드포인트로_세어_통과한다() {
        assertThat(PostDraft.parse(new PostSubmission("FREE", "😀".repeat(100), "본문"))
                        .title())
                .isEqualTo("😀".repeat(100));
    }

    @Test
    void 본문이_없거나_보이는_글자가_없거나_3000자를_넘으면_거절한다() {
        for (String body : new String[] {null, "", " \r\n\t ", "가" + (char) 0xD83D, "가\0나", "가".repeat(3001)}) {
            assertValidationError(new PostSubmission("FREE", "제목", body));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0x07, 0x0b, 0x0c, 0x7f, 0x85, 0x9f})
    void 본문에_LF와_TAB_밖의_제어_문자가_있으면_거절한다(int codePoint) {
        assertValidationError(new PostSubmission("FREE", "제목", "가" + Character.toString(codePoint) + "나"));
    }

    @Test
    void 본문의_가운데_줄바꿈과_탭은_남기고_앞뒤_공백과_줄바꿈은_지운다() {
        PostDraft draft = PostDraft.parse(new PostSubmission("FREE", "제목", "\r\n  첫 줄\r둘째\t줄\r\n\r\n셋째 줄  \n"));

        assertThat(draft.body()).isEqualTo("첫 줄\n둘째\t줄\n\n셋째 줄");
    }

    @Test
    void 본문_3000자는_이모지여도_코드포인트로_세어_통과한다() {
        assertThat(PostDraft.parse(new PostSubmission("FREE", "제목", "😀".repeat(3000)))
                        .body())
                .isEqualTo("😀".repeat(3000));
    }

    @Test
    void 내용_해시는_v1_NUL_분류_제목_본문의_SHA256_hex다() {
        PostDraft draft = new PostDraft(BoardCategory.RECRUITMENT, "제목", "본문");

        assertThat(draft.requestHash()).isEqualTo("b1d059876bc6dd66159ac49a0d618a24c9671d9905b2c0272a4531a256a8c1b3");
    }

    @Test
    void 정리하면_같은_내용은_해시가_같다() {
        PostDraft first = PostDraft.parse(new PostSubmission("FREE", "제목", "첫 줄\n둘째 줄"));
        PostDraft again = PostDraft.parse(new PostSubmission("FREE", "  제목 ", "첫 줄\r\n둘째 줄\r\n"));

        assertThat(again.requestHash()).isEqualTo(first.requestHash());
    }

    @Test
    void 분류_제목_본문_중_하나라도_다르면_해시가_다르고_필드_경계도_구별한다() {
        String base = new PostDraft(BoardCategory.FREE, "ab", "c").requestHash();

        assertThat(new PostDraft(BoardCategory.RECRUITMENT, "ab", "c").requestHash())
                .isNotEqualTo(base);
        assertThat(new PostDraft(BoardCategory.FREE, "abc", "c").requestHash()).isNotEqualTo(base);
        assertThat(new PostDraft(BoardCategory.FREE, "ab", "cd").requestHash()).isNotEqualTo(base);
        assertThat(new PostDraft(BoardCategory.FREE, "a", "bc").requestHash()).isNotEqualTo(base);
    }

    @Test
    void 정리한_분류_제목_본문으로_초안을_만든다() {
        PostDraft draft =
                PostDraft.parse(new PostSubmission("RECRUITMENT", "  송년회 듀오 찾습니다  ", "12/20 19시\r\n음향 준비됨\r\n"));

        assertThat(draft).isEqualTo(new PostDraft(BoardCategory.RECRUITMENT, "송년회 듀오 찾습니다", "12/20 19시\n음향 준비됨"));
    }
}
