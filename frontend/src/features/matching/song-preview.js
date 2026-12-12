// 결과 카드에서 곡 듣기 (NSU-90)
// - 체험 모드: 실제 음원 대신 곡마다 정한 빠르기와 박자(16칸)를 짧은 소리로 들려준다 (use-track-player.js)
// - 서버 연결 모드: 즉시 추천의 재생 주소 API(NSU-219)가 생기기 전까지 재생 버튼을 숨긴다 (계약 02 §8.3)
//   API가 생기면 track에 url(Signed URL)을 넣어 <audio>로 재생한다
import { formatDuration } from './song-results.js';

// 체험 소리 길이(초). 올리는 곡 길이(56~60초, 계약 04 §2.2)에 맞춘다
export const PREVIEW_SECONDS = 59;

function hashOf(text) {
  let hash = 17;
  for (const ch of String(text)) hash = (hash * 31 + ch.charCodeAt(0)) % 104729;
  return hash;
}

// 추천 곡 → 재생기에 넘길 곡 정보. 재생할 수 없으면 null
// canPlay: 이 화면에서 곡 듣기를 쓸 수 있는지 (지금은 체험 모드만)
export function previewTrackOf(item, { canPlay }) {
  if (!canPlay || typeof item?.musicId !== 'string' || !item.musicId) return null;
  const hash = hashOf(item.musicId);
  // 16칸 중 첫 박은 늘 치고, 나머지는 곡마다 다르게
  const beats = Array.from({ length: 16 }, (_, i) => i === 0 || i % 4 === 0 || ((hash >> i) & 1) === 1);
  return { key: item.musicId, duration: PREVIEW_SECONDS, bpm: 76 + (hash % 64), beats };
}

// 재생 위치 → '0:19 / 0:59'
export function playbackText(position, duration) {
  return `${formatDuration(position)} / ${formatDuration(duration)}`;
}

// 재생 위치 → 0~100 (%)
export function progressPercent(position, duration) {
  if (!Number.isFinite(position) || !Number.isFinite(duration) || duration <= 0) return 0;
  return Math.min(100, Math.max(0, (position / duration) * 100));
}

// 듣는 카드에 보일 음파 막대 높이 (0.25~1). 곡마다 같고, 실제 음원을 분석한 값이 아니라 꾸밈이다
// 박자가 있는 칸은 높게, 없는 칸은 낮게 해서 들리는 박자와 모양을 맞춘다
export const WAVE_BARS = 32;
export function waveBars(track, count = WAVE_BARS) {
  if (!track) return [];
  const seed = hashOf(track.key);
  return Array.from({ length: count }, (_, i) => {
    const onBeat = track.beats?.[i % 16] ? 1 : 0;
    const wobble = ((seed >> (i % 13)) & 7) / 7;
    return Math.round((0.25 + onBeat * 0.45 + wobble * 0.3) * 100) / 100;
  });
}
