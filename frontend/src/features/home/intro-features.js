// 홈 02 구간(서비스 소개)의 기능 탭 3개 (NSU-183, Figma '02 · 탭 장면 1~3 (사선 사진)')
// title은 줄 단위 배열, em은 제목에서 핫핑크로 강조할 단어, focus는 사선 틀 안에서 사진의 어느 쪽을 보일지(object-position)
// ready=false면 '준비 중' 표시 (DESIGN.md 1장: 연결 전 기능은 솔직하게 표시)
export const INTRO_FEATURES = [
  {
    id: 'matching',
    icon: 'sparkles',
    label: 'AI 음악 매칭',
    title: ['AI 음악 매칭'],
    em: '매칭',
    body: '등록한 행사 설명을 AI가 해석하고, CLAP이 곡과의 음악 유사도를 계산해요. 가까운 10곡부터 템포와 리듬 정보, 추천 이유를 함께 보여 줘요.',
    focus: 'center',
    ready: true,
  },
  {
    id: 'chat',
    icon: 'chat',
    label: '1:1 대화로 바로 연결',
    title: ['1:1 대화로', '바로 연결'],
    em: '대화',
    body: '마음에 드는 아티스트를 찾으면 중간 과정 없이 직접 일정과 공연 조건을 이야기해요.',
    focus: 'left center',
    ready: false,
  },
  {
    id: 'info',
    icon: 'layers',
    label: '서로 필요한 정보를 한눈에',
    title: ['서로 필요한', '정보를 한눈에'],
    em: '정보',
    body: '행사 관계자는 아티스트의 곡과 공연 가능 일정을, 아티스트는 행사 정보와 원하는 분위기를 미리 확인해요.',
    focus: 'left center',
    ready: true,
  },
];

// 탭 사이 키보드 이동: 방향키는 앞뒤로(끝에서 처음으로 돌아감), Home·End는 처음·끝.
// 다른 키면 null
export function tabIndexForKey(key, index, count) {
  if (count <= 0) return null;
  const last = count - 1;
  const target = {
    ArrowRight: index === last ? 0 : index + 1,
    ArrowDown: index === last ? 0 : index + 1,
    ArrowLeft: index === 0 ? last : index - 1,
    ArrowUp: index === 0 ? last : index - 1,
    Home: 0,
    End: last,
  }[key];
  return target ?? null;
}

// 제목 한 줄을 [앞, 강조 단어, 뒤]로 나눔. 그 줄에 강조 단어가 없으면 [줄 전체]
export function splitEmphasis(line, em) {
  const at = em ? line.indexOf(em) : -1;
  if (at < 0) return [line];
  return [line.slice(0, at), em, line.slice(at + em.length)];
}
