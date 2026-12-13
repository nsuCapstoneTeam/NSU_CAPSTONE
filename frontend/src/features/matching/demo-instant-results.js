// 체험(demo) 모드의 즉시 추천 예시 결과 (NSU-126). 서버 응답(계약 02 §8.3)과 같은 모양으로 만든다.
// 실제 추천이 아니라 화면을 확인하기 위한 예시 값이다. 고른 조건에 따라 순서만 바뀐다.

const ARTIST_NAMES = [
  '하늘색 밴드', '윤슬', '모노 트리오', '리듬크루', 'DJ NOVA', '서하', '블루아워', '오렌지데이',
  '웨이브', '온유', '하린', '노을빛', '스텔라', '파도소리', '라온', '새봄', '코튼', '유월',
];
const SONG_TITLES = [
  '새벽의 정원', '여름 끝의 편지', 'Golden Hour', '네온 러너', 'Midnight Drive', '바람의 노래',
  'Blue Wave', '시티 라이트', 'Pulse', '마지막 축제', '첫눈', '노을 산책', 'Starlight', '파도 위에서',
  '봄의 왈츠', '작은 방', 'Cotton Cloud', '유월의 밤', '빛의 속도', '한여름 밤',
];

export const DEMO_ELIGIBILITY_TEXT = '계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다.';

// 고른 조건 → 0~(n-1) 사이를 고르게 섞는 시작점 (같은 조건이면 같은 결과)
function seedOf(body) {
  const text = JSON.stringify(body);
  let hash = 7;
  for (const ch of text) hash = (hash * 31 + ch.charCodeAt(0)) % 9973;
  return hash;
}

const uuid = (prefix, n) => `0192f3${prefix}-0000-7000-8000-${String(n).padStart(12, '0')}`;

// 예시 Trust Profile. 관측 수에 맞춰 신뢰도·창 크기·근거를 서로 맞춘다 (계약 01 §4.2·§4.5)
// 관측 7건인 아티스트(index % 6 === 4) 중 하나만 공연 직전 취소 1건과 주의 신호를 가진다
const OBSERVATIONS = [0, 2, 5, 12, 7, 1];
const RISKY_INDEX = 4;

function trustProfileOf(index) {
  const observations = OBSERVATIONS[index % OBSERVATIONS.length];
  const level = observations <= 3 ? 'LOW' : observations <= 9 ? 'MEDIUM' : 'HIGH';
  const risky = index === RISKY_INDEX;
  const lateCancellations = risky ? 1 : 0;
  return {
    artistId: uuid('a4', index + 1),
    policyVersion: 'reliability-v1',
    verifications: index % 3 === 2 ? [] : [{ type: 'IDENTITY', provider: null }],
    reliability: {
      confidenceLevel: level,
      observationCount: observations,
      ratePercent: level === 'LOW' ? null : 80 + (index % 5) * 4,
    },
    evidence: {
      observations: {
        completedCount: observations - lateCancellations,
        artistCancellations: {
          noticeAtLeast7DaysCount: 0,
          notice24HoursTo7DaysCount: 0,
          noticeUnder24HoursCount: lateCancellations,
        },
        noShowCount: 0,
      },
      exclusions: [],
    },
    riskSignals: risky
      ? [
          {
            type: 'LATE_ARTIST_CANCELLATION',
            count: lateCancellations,
            windowObservationCount: Math.min(14, observations),
            lastOccurredMonth: '2026-08',
          },
        ]
      : [],
    activityFreshness: {
      lastPerformedMonth: observations ? `2026-${String(5 + (index % 6)).padStart(2, '0')}` : null,
      completedCountLast12Months: Math.min(observations - lateCancellations, 4),
    },
  };
}

// 체험 모드의 아티스트 프로필 (계약 09 §3과 같은 모양, NSU-90). 결과 카드의 장르 색과 프로필 보기가 쓴다
// 예시 아티스트마다 장르·공연 형태·지역·출연료를 정해 둔다. 실제 프로필이 아니다
const DEMO_GENRES = [
  ['ROCK'], ['BALLAD', 'CLASSICAL'], ['JAZZ'], ['HIPHOP', 'RNB_SOUL'], ['ELECTRONIC'], ['POP', 'BALLAD'],
  ['JAZZ', 'CLASSICAL'], ['POP'], ['ELECTRONIC', 'HIPHOP'], ['ACOUSTIC'], ['RNB_SOUL'], ['ACOUSTIC', 'BALLAD'],
  ['POP', 'ELECTRONIC'], ['ROCK', 'ACOUSTIC'], ['TROT'], ['CLASSICAL'], ['JAZZ', 'RNB_SOUL'], ['ROCK', 'POP'],
];
const DEMO_TYPES = [['BAND'], ['SOLO'], ['BAND'], ['DUO_GROUP'], ['DJ'], ['SOLO']];

export function demoArtistProfile(artistId) {
  const match = /^0192f3a4-0000-7000-8000-(\d{12})$/.exec(artistId ?? '');
  const index = match ? Number(match[1]) - 1 : -1;
  if (index < 0 || index >= ARTIST_NAMES.length) return null;
  return {
    name: ARTIST_NAMES[index],
    bio: `${ARTIST_NAMES[index]}의 예시 소개예요. 체험판이라 실제 아티스트 정보가 아니에요.`,
    artistTypes: DEMO_TYPES[index % DEMO_TYPES.length],
    genres: DEMO_GENRES[index],
    regionCodes: index % 2 ? ['11', '41'] : ['11'],
    feeMin: 300000 + (index % 4) * 200000,
    feeMax: 800000 + (index % 4) * 300000,
    updatedAt: '2026-12-01T10:00:00+09:00',
    profileImageUrl: null,
  };
}

// 체험 모드의 관심 아티스트 목록 항목 (계약 18 §2.2와 같은 모양, NSU-260). 예시 아티스트가 아니면 null
export function demoSavedArtist(artistId) {
  const profile = demoArtistProfile(artistId);
  if (!profile) return null;
  const { name, artistTypes, genres, regionCodes, feeMin, feeMax, profileImageUrl } = profile;
  return {
    artistId,
    savedAt: null,
    artist: { name, profileImageUrl, artistTypes, genres, regionCodes, feeMin, feeMax },
    trustProfile: trustProfileOf(Number(artistId.slice(-12)) - 1),
  };
}

// 요청 본문(고른 조건) → { recommendations: [...] } (최대 20곡, rank 오름차순, 유사도는 같거나 작아짐)
export { trustProfileOf as demoTrustProfile };

export function buildDemoInstantResults(body) {
  const seed = seedOf(body);
  const count = 18;
  const recommendations = Array.from({ length: count }, (_, i) => {
    const pick = (seed + i * 7) % ARTIST_NAMES.length;
    return {
      rank: i + 1,
      musicId: uuid('d1', pick + 1),
      music: { title: `${SONG_TITLES[(seed + i * 3) % SONG_TITLES.length]} (AI 생성 시연 음원)` },
      artistId: uuid('a4', pick + 1),
      artist: { name: ARTIST_NAMES[pick], profileImageUrl: null },
      isNewArtist: pick % 5 === 1,
      availability: 'AVAILABLE',
      matching: {
        musicSimilarity: Math.max(40, 88 - i * 2 - (seed % 3)),
        details: {},
        reasons: [
          { item: 'MUSIC_SIMILARITY', text: '고른 음악 조건과 음악적으로 가까운 곡입니다.' },
          { item: 'ELIGIBILITY', text: DEMO_ELIGIBILITY_TEXT },
        ],
      },
      eligibility: { passedConditions: ['ACCOUNT_ACTIVE', 'COPYRIGHT_SATISFIED'] },
      trustProfile: trustProfileOf(pick),
    };
  });
  return { recommendations };
}
