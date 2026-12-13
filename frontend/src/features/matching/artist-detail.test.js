// 아티스트 정보 모달 값 테스트 (실행: node --test src/features/matching/artist-detail.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { artistDetailView, profileErrorView } from './artist-detail.js';
import { toArtistProfile } from './artist-profile-api.js';

const ITEM = {
  artistId: '0192f3a4-0000-7000-8000-000000000006',
  artist: { name: '서하', profileImageUrl: null },
  trustProfile: {
    verifications: [
      { type: 'IDENTITY', provider: null },
      { type: 'EXTERNAL_ACCOUNT', provider: 'YOUTUBE' },
    ],
    reliability: { confidenceLevel: 'MEDIUM', observationCount: 7, ratePercent: 92 },
    activityFreshness: { lastPerformedMonth: '2026-10', completedCountLast12Months: 3 },
    riskSignals: [{ type: 'LATE_ARTIST_CANCELLATION', count: 1, windowObservationCount: 7 }],
  },
};
const PROFILE = toArtistProfile({
  name: '서하',
  bio: '싱어송라이터예요.',
  artistTypes: ['SOLO'],
  genres: ['POP', 'BALLAD'],
  regionCodes: ['11', '41'],
  feeMin: 500000,
  feeMax: 1100000,
  updatedAt: '2026-12-01T10:00:00+09:00',
  profileImageUrl: null,
});

describe('artistDetailView', () => {
  it('프로필과 추천 항목의 확인 정보를 합친다', () => {
    const view = artistDetailView(ITEM, PROFILE);
    assert.equal(view.name, '서하');
    assert.equal(view.initial, '서');
    assert.equal(view.noProfile, false);
    assert.equal(view.sub, '솔로');
    assert.deepEqual(view.genres, ['POP', 'BALLAD']);
    assert.deepEqual(view.meta, [
      ['공연 형태', '솔로'],
      ['출연료', '50만~110만 원'],
      ['공연 가능 지역', '서울특별시, 경기도'],
    ]);
    assert.deepEqual(view.checks, [
      { label: '실명 본인확인', lights: true },
      { label: 'YouTube 채널 제어권 확인', lights: false },
    ]);
    assert.match(view.reliability, /92%/);
    assert.equal(view.risks.length, 1);
  });
  it('프로필이 없으면 이름은 추천 항목에서, 프로필 칸은 비운다', () => {
    const view = artistDetailView(ITEM, toArtistProfile({ name: null, artistTypes: [], genres: [], regionCodes: [], updatedAt: null }));
    assert.equal(view.noProfile, true);
    assert.equal(view.name, '서하');
    assert.equal(view.sub, '프로필을 아직 채우지 않았어요');
    assert.deepEqual(view.meta, []);
    assert.equal(view.bio, null);
  });
  it('이름이 어디에도 없으면 고정 문구, 확인 항목이 없으면 빈 목록', () => {
    const view = artistDetailView({ artistId: 'x', artist: {}, trustProfile: {} }, null);
    assert.equal(view.name, '이름 없는 아티스트');
    assert.equal(view.initial, '?');
    assert.deepEqual(view.checks, []);
  });
});

describe('profileErrorView', () => {
  it('404는 볼 수 없는 아티스트, 401은 로그인, 그 밖에는 다시 시도', () => {
    assert.equal(profileErrorView({ code: 'ARTIST_NOT_FOUND', status: 404 }).kind, 'gone');
    assert.equal(profileErrorView({ code: 'AUTHENTICATION_REQUIRED', status: 401 }).kind, 'login');
    assert.equal(profileErrorView({ code: 'NETWORK_ERROR' }).kind, 'retry');
  });
});
