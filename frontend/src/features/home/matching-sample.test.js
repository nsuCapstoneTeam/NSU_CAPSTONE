// 홈 03 예시 데이터 테스트 (실행: node --test src/features/home/matching-sample.test.js)
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { demoArtistProfile } from '../matching/demo-instant-results.js';
import { sampleRecommendations } from './matching-sample.js';

test('추천 결과 예시 카드의 artistId는 체험 Trust Profile과 같고 체험 프로필(장르)을 불러올 수 있다', () => {
  const items = sampleRecommendations(4);
  assert.equal(items.length, 4);
  for (const item of items) {
    assert.equal(item.artistId, item.trustProfile.artistId);
    const profile = demoArtistProfile(item.artistId);
    assert.ok(profile, item.artistId);
    assert.ok(profile.genres.length > 0);
  }
});
