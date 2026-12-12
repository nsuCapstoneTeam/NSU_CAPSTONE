// 홈 03 구간(음악 매칭, NSU-188)의 예시 데이터. 실제 추천 결과가 아닙니다.
// 순위는 음악 유사도 하나로만 정합니다(서버 협의 012). 홈 03은 순위에 쓰는 정보만 보여 줍니다.
import { demoTrustProfile } from '../matching/demo-instant-results.js';
import { EMPTY_SELECTION, describeSelection, toggleChoice } from '../matching/music-conditions.js';
import { buildSongResults } from '../matching/song-results.js';

export const MATCHING_SAMPLE = {
  // 1위 곡의 음악 유사도 (0~100 변환 공식은 NSUAI-12에서 정함)
  similarity: 86,
  // 행사 관계자가 고른 음악 조건. [항목, 화면 이름, 영어 문구]
  // 조건판(condition-board.jsx)은 모든 선택지를 보여 주고(NSU-259로 범위를 넓힘), 예시로 이 조건들을 고름. 템포는 고르지 않음
  // 영어 문구는 Spring 매핑 v1과 같음 (docs/adr/recommendation_search_input/00_canonical_keyphrase.md, AI 검증 전)
  conditions: [
    ['행사 종류', '결혼식', 'for a wedding'],
    ['장르', '재즈, 클래식', 'jazz or classical'],
    ['분위기', '차분한', 'calm'],
    ['보컬', '연주곡', 'instrumental'],
  ],
  // 홈 03 음악 유사도 계기판의 '고른 키워드' 칩 (위 조건 중 화면 이름 예시)
  keywords: ['결혼식', '재즈', '차분한', '연주곡'],
  // 위 조건으로 Spring이 만드는 검색 문구. 문장 틀: [분위기] [템포] [연주곡] [장르들] music [보컬] [for 행사 종류]
  keyphrase: 'calm instrumental jazz or classical music for a wedding',
  song: { title: '새벽의 정원', artist: '하늘색 밴드' },
};

// 고른 음악 조건 장면에서 체크박스를 하나씩 누르는 순서 [축, 코드] (위 conditions와 같은 조건)
export const SAMPLE_PICKS = [
  ['eventType', 'WEDDING'],
  ['genres', 'JAZZ'],
  ['genres', 'CLASSICAL'],
  ['mood', 'CALM'],
  ['vocal', 'INSTRUMENTAL'],
];

// 앞에서 count개를 누른 뒤의 선택과 문장. 반환: { selection, sentence }
export function sampleSelection(count) {
  const selection = SAMPLE_PICKS.slice(0, Math.max(0, count)).reduce(
    (current, [key, code]) => toggleChoice(current, key, code),
    EMPTY_SELECTION,
  );
  return { selection, sentence: describeSelection(selection) };
}

// 고른 순서대로 문장에 들어가는 낱말 (SAMPLE_PICKS와 같은 순서)
export const SAMPLE_PICK_WORDS = ['결혼식', '재즈', '클래식', '차분한', '연주곡'];

// 앞에서 count개를 고른 문장을 낱말 조각으로 (낱말이 날아가 꽂힐 자리를 찾을 때 씀)
// slot: SAMPLE_PICKS 몇 번째로 들어온 낱말인지, glue: 앞 낱말에 붙여 씀(조사), lead: 낱말과 함께 들어오는 이음말('또는')
// 문장 틀은 describeSelection과 같음: [행사]에 어울리는 [분위기] [장르 또는 장르] [연주곡|음악]을 찾고 있어요.
// 이어 붙이면 sampleSelection(count).sentence와 같은 글이 됨 (테스트로 확인)
export function sampleSentencePieces(count) {
  if (count <= 0) return [];
  const has = (i) => count > i;
  const word = (slot) => ({ slot, text: SAMPLE_PICK_WORDS[slot] });
  const pieces = [word(0), { text: '에', glue: true }, { text: '어울리는' }];
  if (has(3)) pieces.push(word(3));
  if (has(1)) pieces.push(word(1));
  if (has(2)) pieces.push({ ...word(2), lead: '또는' });
  pieces.push(has(4) ? word(4) : { text: '음악' }, { text: '을', glue: true }, { text: '찾고' }, { text: '있어요.' });
  return pieces;
}

// 낱말 조각을 한 줄 글로
export function joinPieces(pieces) {
  return pieces.map((piece, i) => (i === 0 || piece.glue ? '' : ' ') + (piece.lead ? `${piece.lead} ` : '') + piece.text).join('');
}

// 홈 03에서 함께 보는 필수 조건 (계약 02 §2.3 코드). 공연 형태는 행사가 정했을 때만 보므로 뺌
export const SAMPLE_PASSED = [
  'ACCOUNT_ACTIVE',
  'COPYRIGHT_SATISFIED',
  'SCHEDULE_AVAILABLE',
  'REGION_REACHABLE',
  'BUDGET_WITHIN_RANGE',
];

// 추천 결과 장면의 예시 카드 (계약 02 §2.1 원소 모양). 곡과 점수는 음악 유사도 계기판과 같은 체험 데이터
// artistId는 체험 Trust Profile과 같은 체험 아티스트 ID. 카드가 이 ID로 체험 프로필(장르 색)을 불러옴 (NSU-90)
export function sampleRecommendations(count = 4) {
  return buildSongResults(new Date(0))
    .items.slice(0, count)
    .map((item, index) => {
      const trustProfile = demoTrustProfile(index);
      return {
        rank: item.rank,
        musicId: item.music.id,
        music: { title: item.music.title },
        artistId: trustProfile.artistId,
        artist: { name: item.artist.name, profileImageUrl: null },
        isNewArtist: item.isNewArtist,
        availability: item.availability,
        matching: {
          musicSimilarity: item.musicSimilarity,
          details: {},
          reasons: [
            { item: 'MUSIC_SIMILARITY', text: '고른 음악 조건과 음악적으로 가까운 곡입니다.' },
            { item: 'ELIGIBILITY', text: '필수 조건을 모두 통과했습니다.' },
          ],
        },
        eligibility: { passedConditions: SAMPLE_PASSED },
        trustProfile,
      };
    });
}
