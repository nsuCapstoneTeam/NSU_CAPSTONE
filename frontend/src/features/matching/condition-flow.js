// 아티스트 매칭 조건을 한 질문씩 고르는 흐름 (NSU-277)
// 질문 순서는 music-conditions.js의 AXES(행사 종류 → 장르 → 분위기 → 템포 → 보컬)를 그대로 쓴다.
// 하나만 고르는 질문은 고르면 0.5초 뒤 다음 질문으로 넘어간다. 장르(여러 개)와 마지막 보컬은 넘어가지 않는다.
// 결과 화면의 조건 칩을 눌러 고치러 온 질문(editing)도 넘어가지 않고 다시 추천받기를 보여 준다.
import { AXES, choiceLabel, hasCondition } from './music-conditions.js';

export const STEP_COUNT = AXES.length;
// 고른 아이콘을 CD 가운데에 보여 주는 시간 (Figma '고르면 0.5초 보여 주고 넘어가기')
export const AUTO_ADVANCE_MS = 500;

// 어느 화면을 보일지: 찾는 중 → 결과(질문 화면을 열지 않았을 때) → 질문
export function pageView({ loading, hasResults, picking }) {
  if (loading) return 'loading';
  return hasResults && !picking ? 'results' : 'pick';
}

// 화면에 들어왔을 때 질문 화면을 열어 둘지. 결과가 있거나 검색이 진행 중이면 열지 않아서, 검색이 끝나면 결과가 보인다
export function initialPicking({ hasResults, loading }) {
  return !hasResults && !loading;
}

export const stepAxis = (index) => AXES[index] ?? null;
export const stepOfAxis = (key) => AXES.findIndex((axis) => axis.key === key);
export const stepLabel = (index) => `${index + 1} / ${STEP_COUNT}`;

// 그 질문에서 고른 것이 있는지
export function isAnswered(axisKey, selection) {
  const value = selection?.[axisKey];
  return Array.isArray(value) ? value.length > 0 : Boolean(value);
}

// 선택지를 누른 뒤 다음 질문으로 넘어갈지
// before·after: 누르기 전과 뒤의 선택, editing: 결과에서 고치러 온 질문인지
export function shouldAutoAdvance(axisKey, before, after, { editing = false } = {}) {
  const index = stepOfAxis(axisKey);
  const axis = stepAxis(index);
  if (!axis || axis.multiple || editing || index >= STEP_COUNT - 1) return false;
  const value = after?.[axisKey] ?? null;
  return value !== null && value !== (before?.[axisKey] ?? null);
}

// 아래 띠의 주 버튼: { kind: 'next' | 'search', label, disabled }
export function primaryAction(index, selection, { editing = false } = {}) {
  const canSearch = hasCondition(selection);
  if (editing) return { kind: 'search', label: '이 조건으로 다시 추천받기', disabled: !canSearch };
  if (index >= STEP_COUNT - 1) return { kind: 'search', label: '이 조건으로 추천받기', disabled: !canSearch };
  const axis = stepAxis(index);
  if (!isAnswered(axis.key, selection)) return { kind: 'next', label: '건너뛰기', disabled: false };
  return { kind: 'next', label: `다음: ${stepAxis(index + 1).label}`, disabled: false };
}

// [바로 추천받기]를 보일지: 찾을 수 있는 조건이 있고, 마지막 질문이나 고치러 온 질문이 아닐 때
export function showQuickSearch(index, selection, { editing = false } = {}) {
  return !editing && index < STEP_COUNT - 1 && hasCondition(selection);
}

// 받침이 있으면 '을', 없으면 '를' (한글이 아니면 '를')
function objectParticle(word) {
  const last = word.charCodeAt(word.length - 1);
  if (last < 0xac00 || last > 0xd7a3) return '를';
  return (last - 0xac00) % 28 ? '을' : '를';
}

// 고른 뒤 화면 읽기로 알려 줄 문장. 예: '결혼식을 골랐어요. 2단계, 장르'
// nextIndex가 없으면(넘어가지 않으면) 고른 것만 알린다
export function choiceAnnouncement(axisKey, code, nextIndex = null) {
  const name = choiceLabel(axisKey, code);
  if (!name) return '';
  const picked = `${name}${objectParticle(name)} 골랐어요.`;
  const next = stepAxis(nextIndex);
  return next ? `${picked} ${nextIndex + 1}단계, ${next.label}` : picked;
}
