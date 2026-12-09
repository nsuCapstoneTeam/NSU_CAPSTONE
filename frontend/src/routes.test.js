import test from 'node:test';
import assert from 'node:assert/strict';
import {
  ROUTES,
  artistIdOf,
  artistTrustPath,
  eventDetailPath,
  eventIdOf,
  hasRouteId,
  musicCopyrightPath,
  musicIdOf,
  navPageOf,
  pageOf,
  pathOf,
  pathWithId,
  routeIdOf,
  titleOf,
} from './routes.js';

test('화면 이름과 주소가 서로 바뀐다', () => {
  for (const [page, path] of Object.entries(ROUTES)) {
    assert.equal(pathOf(page), path);
    assert.equal(pageOf(path), page);
  }
  assert.equal(new Set(Object.values(ROUTES)).size, Object.keys(ROUTES).length);
});

test('주소 끝의 / · 대소문자 · 쿼리는 무시하고, 모르는 주소는 홈', () => {
  assert.equal(pageOf('/events/'), 'events');
  assert.equal(pageOf('/Match'), 'match');
  assert.equal(pageOf('/login/organizer?from=qr'), 'organizer-login');
  assert.equal(pageOf('//board'), 'board');
  assert.equal(pageOf('/없는-화면'), 'home');
  assert.equal(pageOf(''), 'home');
  assert.equal(pathOf('없는-화면'), '/');
});

test('객체가 물려받은 이름(toString 등)은 모르는 화면으로 본다', () => {
  for (const name of ['toString', 'constructor', 'hasOwnProperty', '__proto__']) {
    assert.equal(pathOf(name), '/', name);
    assert.equal(titleOf(name), 'CLAP SOUND', name);
  }
  assert.equal(pageOf('/toString'), 'home');
  assert.equal(pageOf('/constructor'), 'home');
});

test('가입 완료는 주소로 바로 열면 홈, 뒤로 가기로 돌아올 때는 그대로', () => {
  assert.equal(pageOf('/signup/complete', { onLoad: true }), 'home');
  assert.equal(pageOf('/signup/complete'), 'signup-complete');
  assert.equal(pageOf('/signup/artist', { onLoad: true }), 'artist-signup');
});

test('탭 제목', () => {
  assert.equal(titleOf('events'), '행사 찾기 · CLAP SOUND');
  assert.equal(titleOf('home'), 'CLAP SOUND');
});

test('개인정보 처리방침은 /privacy이고 탭 제목이 정해져 있다 (ADR demo_environment/00 §2)', () => {
  assert.equal(pageOf('/privacy'), 'privacy');
  assert.equal(pageOf('/privacy', { onLoad: true }), 'privacy');
  assert.equal(titleOf('privacy'), '개인정보 처리방침 · CLAP SOUND');
});

test('행사 상세는 /events/{eventId}이고 ID를 바꾸지 않는다 (NSU-197)', () => {
  const id = '01937a5e-8c2b-7e41-9a7d-4f1c2b3e5d6a';
  assert.equal(pageOf(`/events/${id}`), 'event-detail');
  assert.equal(pageOf(`/events/${id}/`, { onLoad: true }), 'event-detail');
  assert.equal(eventIdOf(`/events/${id}?from=qr`), id);
  assert.equal(eventIdOf('/events/ABC'), 'ABC');
  assert.equal(eventIdOf(eventDetailPath('a b/c')), 'a b/c');
  assert.equal(eventDetailPath(id), `/events/${id}`);
  assert.equal(titleOf('event-detail'), '행사 상세 · CLAP SOUND');
});

test('행사 찾기 주소와 다른 주소는 행사 상세가 아니다', () => {
  assert.equal(eventIdOf('/events'), null);
  assert.equal(eventIdOf('/events/'), null);
  assert.equal(eventIdOf('/events/a/b'), null);
  assert.equal(pageOf('/events'), 'events');
  assert.equal(pageOf('/events/a/b'), 'home');
});

test('행사 상세에서는 주메뉴의 행사 찾기를 강조하고, 다른 화면은 그대로다', () => {
  assert.equal(navPageOf('event-detail'), 'events');
  assert.equal(navPageOf('events'), 'events');
  assert.equal(navPageOf('mypage'), 'mypage');
  assert.equal(navPageOf('toString'), 'toString');
});

test('저작권 등록 정보는 /mypage/music/{musicId}/copyright이고 주메뉴는 마이페이지 (NSU-199)', () => {
  const id = '0192f3c8-5d6e-7f80-9a1b-2c3d4e5f6a7b';
  assert.equal(pageOf(`/mypage/music/${id}/copyright`), 'music-copyright');
  assert.equal(pageOf(`/mypage/music/${id}/copyright/`, { onLoad: true }), 'music-copyright');
  assert.equal(musicIdOf(`/mypage/music/${id}/copyright?x=1`), id);
  assert.equal(musicIdOf(musicCopyrightPath('a b/c')), 'a b/c');
  assert.equal(musicCopyrightPath(id), `/mypage/music/${id}/copyright`);
  assert.equal(musicIdOf('/mypage'), null);
  assert.equal(musicIdOf('/mypage/music/a'), null);
  assert.equal(pageOf('/mypage/music/a'), 'home');
  assert.equal(navPageOf('music-copyright'), 'mypage');
  assert.equal(titleOf('music-copyright'), '저작권 등록 정보 · CLAP SOUND');
});

test('아티스트 확인 항목은 /artists/{artistId}/trust이고 주메뉴는 아티스트 매칭 (NSU-198)', () => {
  const id = '0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f';
  assert.equal(pageOf(`/artists/${id}/trust`), 'artist-trust');
  assert.equal(pageOf(`/artists/${id}/trust/`, { onLoad: true }), 'artist-trust');
  assert.equal(artistIdOf(`/artists/${id}/trust?from=demo`), id);
  assert.equal(artistIdOf(artistTrustPath('a b/c')), 'a b/c');
  assert.equal(artistIdOf('/artists'), null);
  assert.equal(pageOf('/artists/a'), 'home');
  assert.equal(navPageOf('artist-trust'), 'match');
  assert.equal(titleOf('artist-trust'), '아티스트 확인 항목 · CLAP SOUND');
});

test('주소에 ID가 들어가는 화면은 한 표로 다룬다', () => {
  assert.equal(hasRouteId('event-detail'), true);
  assert.equal(hasRouteId('mypage'), false);
  assert.equal(hasRouteId('toString'), false);
  assert.equal(routeIdOf('event-detail', '/events/e1'), 'e1');
  assert.equal(routeIdOf('music-copyright', '/events/e1'), null);
  assert.equal(routeIdOf('mypage', '/mypage'), null);
  assert.equal(pathWithId('event-detail', 'e1'), '/events/e1');
  assert.equal(pathWithId('music-copyright', 'm1'), '/mypage/music/m1/copyright');
  assert.equal(pathWithId('artist-trust', 'a1'), '/artists/a1/trust');
  assert.equal(pathWithId('event-detail', null), pathOf('event-detail'));
  assert.equal(pathWithId('mypage', 'x'), '/mypage');
});
