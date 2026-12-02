import { test } from 'node:test';
import assert from 'node:assert/strict';
import { INTRO_FEATURES, splitEmphasis, tabIndexForKey } from './intro-features.js';

test('기능 탭은 3개이고 id가 겹치지 않는다', () => {
  assert.equal(INTRO_FEATURES.length, 3);
  assert.equal(new Set(INTRO_FEATURES.map((f) => f.id)).size, 3);
});

test('화면 글자에 긴 줄표(–, —)를 쓰지 않는다 (DESIGN.md)', () => {
  for (const f of INTRO_FEATURES) {
    const text = [f.label, ...f.title, f.body].join(' ');
    assert.doesNotMatch(text, /[–—]/);
  }
});

test('방향키는 다음·이전 탭으로, 끝에서는 반대쪽 끝으로 간다', () => {
  assert.equal(tabIndexForKey('ArrowRight', 0, 3), 1);
  assert.equal(tabIndexForKey('ArrowRight', 2, 3), 0);
  assert.equal(tabIndexForKey('ArrowDown', 1, 3), 2);
  assert.equal(tabIndexForKey('ArrowLeft', 0, 3), 2);
  assert.equal(tabIndexForKey('ArrowUp', 2, 3), 1);
});

test('Home·End는 처음·끝 탭, 다른 키는 null', () => {
  assert.equal(tabIndexForKey('Home', 2, 3), 0);
  assert.equal(tabIndexForKey('End', 0, 3), 2);
  assert.equal(tabIndexForKey('Enter', 1, 3), null);
  assert.equal(tabIndexForKey('ArrowRight', 0, 0), null);
});

test('강조 단어는 각 기능 제목 안에 있다 (매칭·대화·정보)', () => {
  assert.deepEqual(
    INTRO_FEATURES.map((f) => f.em),
    ['매칭', '대화', '정보'],
  );
  for (const f of INTRO_FEATURES) {
    assert.ok(f.title.some((line) => line.includes(f.em)), f.id);
  }
});

test('제목 줄을 강조 단어 앞·단어·뒤로 나눈다', () => {
  assert.deepEqual(splitEmphasis('1:1 대화로', '대화'), ['1:1 ', '대화', '로']);
  assert.deepEqual(splitEmphasis('AI 음악 매칭', '매칭'), ['AI 음악 ', '매칭', '']);
  assert.deepEqual(splitEmphasis('바로 연결', '대화'), ['바로 연결']);
  assert.deepEqual(splitEmphasis('바로 연결', ''), ['바로 연결']);
});
