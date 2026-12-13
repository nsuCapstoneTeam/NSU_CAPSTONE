// 관심 아티스트 규칙 테스트 (실행: node --test src/features/my-page/saved-artists.test.js)
import test from 'node:test';
import assert from 'node:assert/strict';
import { buildDemoInstantResults } from '../matching/demo-instant-results.js';
import {
  demoSavedItems,
  feeText,
  isSavedArtistList,
  regionText,
  savedArtistCard,
  savedErrorOf,
  toSavedItem,
  toSavedPage,
} from './saved-artists.js';

const ITEM = {
  artistId: '0193a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b',
  savedAt: '2026-12-10T14:03:11+09:00',
  artist: {
    name: '밴드 봄비',
    profileImageUrl: null,
    artistTypes: ['BAND'],
    genres: ['ROCK', 'JAZZ'],
    regionCodes: ['11', '41110'],
    feeMin: 300000,
    feeMax: 800000,
  },
  trustProfile: { verifications: [{ type: 'IDENTITY', provider: null }] },
};

test('저장 목록 형식 확인: 모르는 id가 섞여도 버리지 않고, 배열·문자열이 아니면 버린다 (NSU-139)', () => {
  assert.equal(isSavedArtistList(['a1', '예전-아티스트']), true);
  assert.equal(isSavedArtistList([]), true);
  assert.equal(isSavedArtistList('a1'), false);
  assert.equal(isSavedArtistList(['a1', '']), false);
  assert.equal(isSavedArtistList(['a1', null]), false);
});

test('목록 페이지를 읽는다. 항목 하나라도 artistId가 없으면 null', () => {
  const page = toSavedPage({ items: [ITEM], page: 0, size: 100, totalElements: 1, totalPages: 1 });
  assert.equal(page.totalPages, 1);
  assert.equal(page.items[0].artist.name, '밴드 봄비');
  assert.equal(toSavedPage({ items: [{}], totalPages: 1 }), null);
  assert.equal(toSavedPage({ items: [] }), null);
});

test('프로필이 없는 아티스트(빈 값)도 항목으로 읽는다', () => {
  const item = toSavedItem({ artistId: 'x', artist: { name: null, genres: [], regionCodes: [], feeMin: null, feeMax: null }, trustProfile: {} });
  const card = savedArtistCard(item);
  assert.equal(card.noProfile, true);
  assert.equal(card.name, '이름 없는 아티스트');
  assert.equal(card.sub, '프로필을 아직 채우지 않았어요');
  assert.deepEqual(card.meta, [
    ['공연 가능 지역', '정하지 않았어요'],
    ['출연료', '정하지 않았어요'],
  ]);
});

test('카드: 장르 이름, 지역, 출연료, 확인 배지', () => {
  const card = savedArtistCard(toSavedItem(ITEM));
  assert.equal(card.id, ITEM.artistId);
  assert.match(card.sub, /록/);
  assert.ok((card.sub.match(/·/g) ?? []).length <= 1, card.sub);
  assert.equal(card.meta[0][1], '서울특별시, 경기도 수원시');
  assert.equal(card.meta[1][1], '30만~80만 원');
  assert.ok(card.badge.listItems.length > 0);
});

test('출연료와 지역 문구', () => {
  assert.equal(feeText(500000, 500000), '50만 원');
  assert.equal(feeText(12500, 30000), '12,500원~3만 원');
  assert.equal(feeText(null, 100), '');
  assert.equal(feeText(9, 1), '');
  assert.equal(regionText(['11', '26', '27', '28', '30']), '서울특별시, 부산광역시, 대구광역시 외 2곳');
  assert.equal(regionText(['99']), '');
});

test('카드의 장르 줄에는 가운뎃점이 하나까지만 온다 (DESIGN.md)', () => {
  const card = savedArtistCard(toSavedItem({ ...ITEM, artist: { ...ITEM.artist, genres: ['POP', 'ELECTRONIC', 'RNB_SOUL'] } }));
  assert.ok((card.sub.match(/·/g) ?? []).length <= 1, card.sub);
});

test('체험 모드: 최근에 저장한 아티스트가 먼저 온다', () => {
  const { recommendations } = buildDemoInstantResults({ genres: ['JAZZ'] });
  const [a, b] = [...new Set(recommendations.map((r) => r.artistId))];
  assert.deepEqual(demoSavedItems([a, b]).map((i) => i.artistId), [b, a]);
});

test('체험 모드: 결과의 예시 아티스트는 목록 항목이 되고, 모르는 id는 건너뛴다', () => {
  const { recommendations } = buildDemoInstantResults({ genres: ['ROCK'] });
  const id = recommendations[0].artistId;
  const items = demoSavedItems([id, '예전-아티스트']);
  assert.equal(items.length, 1);
  assert.equal(items[0].artistId, id);
  assert.equal(items[0].artist.name, recommendations[0].artist.name);
  assert.ok(Array.isArray(items[0].trustProfile.verifications));
});

test('오류 안내: 404는 목록에서 빼고, 응답을 못 받으면 다시 읽는다', () => {
  const gone = savedErrorOf({ code: 'ARTIST_NOT_FOUND', status: 404 });
  assert.equal(gone.action, 'drop');
  assert.ok(!gone.message.includes('뺐어요'), '저장 실패를 해제 완료로 안내하지 않음');
  assert.equal(savedErrorOf({ code: 'NETWORK_ERROR' }).action, 'reload');
  assert.equal(savedErrorOf({ code: 'INTERNAL_SERVER_ERROR', status: 500 }).action, 'reload');
  const limit = savedErrorOf({ code: 'SAVED_ARTIST_LIMIT_EXCEEDED', status: 409 });
  assert.equal(limit.action, 'keep');
  assert.match(limit.message, /100명/);
  assert.match(savedErrorOf({ code: 'TOO_MANY_REQUESTS', status: 429, retryAfterSeconds: 30 }).message, /30초 뒤/);
  assert.equal(savedErrorOf({ code: 'SAVED_ARTIST_BUSY', status: 503 }).action, 'keep');
  assert.match(savedErrorOf({ code: 'DEMO_WRITE_NOT_ALLOWED', status: 403 }).message, /시연 서버/);
});
