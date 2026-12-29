import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { useArtistProfiles } from '../matching/use-artist-profiles.js';
import useReducedMotion from '../../hooks/use-reduced-motion.js';
import {
  CARD_CD,
  CARD_DROP,
  CARD_HEIGHT,
  CARD_SPIN,
  CARD_WIDTH,
  CD_SIZE,
  CD_STAND,
  CLOSE_MS,
  DWELL_MS,
  MIN_TEXT,
  OPEN_MS,
  PICK_GROW,
  depthLook,
  dwellStart,
  frontIndex,
  ringSlot,
  shortestTurn,
  switchFrame,
  turnDuration,
} from './result-ring.js';

// 좁은 화면에서는 고리 대신 글 블록의 목록을 씀 (track-matching.css의 960px 기준과 같음)
const NARROW = '(max-width: 960px)';
function subscribeNarrow(onChange) {
  const media = window.matchMedia?.(NARROW);
  media?.addEventListener?.('change', onChange);
  return () => media?.removeEventListener?.('change', onChange);
}
const narrowNow = () => Boolean(window.matchMedia?.(NARROW).matches);
const notNarrow = () => false;

const SLIDE = (CARD_WIDTH - CARD_HEIGHT) / 2;
const CARD_SCALE = CARD_CD / CD_SIZE;
const mod = (v, n) => ((v % n) + n) % n;

// 순위 글자 기본 크기 (track-matching.css .tt-cd-label과 같음)
const LABEL_FONT = 13;

// 한 장면(angle, 넘어가는 모습)의 CD·그림자·이름표·카드 자리 (화면 px, 고리 가운데 기준). transform과 opacity만
// CD는 궤도 위 점에서 CD_STAND만큼 떠 있고 그 점에 그림자가 있음. 뒤쪽일수록 작고 흐림(depthLook)
// 앞자리 CD는 카드가 열리며 궤도에서 내려와 카드 가운데로 감 (그림자와 이름표는 사라짐)
// 앞자리 곡의 CD는 카드 안 크기로 커지며 카드 왼쪽 끝으로 간 뒤, 오른쪽 끝까지 굴러감(움직인 거리만큼 회전)
const cdShift = (frame) => SLIDE * (2 * frame.roll - frame.open);

// spin: 이 CD가 지금까지 돈 각도 (카드에 열려 있는 동안 쌓임, 도)
export function ringStyles({ index, angle, count, frame, picked, place, spin = 0 }) {
  const slot = ringSlot(index, angle, count);
  const atFront = slot.off < 0.5;
  const open = atFront ? frame.open : 0;
  const look = depthLook(slot.depth);
  const slide = atFront ? cdShift(frame) : 0;
  // 앞자리 CD는 카드가 열린 만큼 카드 안 크기로, 누른 CD는 깊이 크기에서 PICK_GROW만큼 더 커짐
  const toCard = look.scale + (CARD_SCALE - look.scale) * open;
  const boosted = look.scale * (1 + (index === picked ? PICK_GROW * frame.boost : 0));
  const scale = Math.max(toCard, boosted);
  // 궤도 위 점 (그림자 자리)
  const px = place.rx * slot.x;
  const py = place.ry * slot.y;
  const stand = ((CD_SIZE / 2) * scale + CD_STAND) * (1 - open);
  const x = px + slide;
  const y = py - stand + CARD_DROP * open;
  const roll = atFront ? (slide / (CARD_CD / 2)) * (180 / Math.PI) : 0;
  const away = (1 - open) * (index === picked ? 1 - frame.boost : 1);
  const r3 = (v) => Math.round(v * 1000) / 1000;
  return {
    cd: {
      transform: `translate(${x.toFixed(1)}px, ${y.toFixed(1)}px) scale(${scale.toFixed(3)})`,
      opacity: r3(look.opacity),
      zIndex: atFront ? 500 : 10 + Math.round(slot.depth * 100),
    },
    spin: { transform: `rotate(${(roll + spin).toFixed(1)}deg)` },
    // 작아진 CD에서도 순위 글자가 화면에서 MIN_TEXT 이상이 되게 가운데 라벨(흰 원과 글자)만 덜 줄임
    label: { transform: `scale(${Math.max(1, MIN_TEXT / (LABEL_FONT * look.scale)).toFixed(3)})` },
    shadow: {
      transform: `translate(${px.toFixed(1)}px, ${py.toFixed(1)}px) scale(${look.scale.toFixed(3)})`,
      opacity: r3(1 - open),
    },
    name: {
      transform: `translate(${px.toFixed(1)}px, ${(py + 10).toFixed(1)}px) translateX(-50%)`,
      opacity: r3(away * (0.75 + 0.25 * slot.depth)),
      // 이름표는 카드(400)보다 위: 양옆 앞 CD의 이름표가 카드 둥근 끝 옆에 걸쳐도 가려지지 않게
      zIndex: 450 + Math.round(slot.depth * 10),
    },
  };
}

// 앞자리 카드(둥근 틀) 모습. 틀은 왼쪽·오른쪽 둥근 끝과 가운데 띠로 만들어, 띠의 가로 크기와 끝의 자리만 바꿈
// 왼쪽 끝은 카드 왼쪽에 머물고, 오른쪽 끝은 CD를 따라감. 띠는 두 끝 사이를 채움
export function cardStyles(frame) {
  const left = -SLIDE * frame.open;
  const right = cdShift(frame);
  return {
    card: { opacity: Math.min(1, frame.open * 4) },
    left: { transform: `translateX(${left.toFixed(1)}px)` },
    right: { transform: `translateX(${right.toFixed(1)}px)` },
    mid: { transform: `translateX(${((left + right) / 2).toFixed(1)}px) scaleX(${frame.roll.toFixed(3)})` },
    glow: { transform: `translateX(${right.toFixed(1)}px)`, opacity: frame.open },
    text: {
      opacity: frame.text,
      transform: `translateX(${(-12 * (1 - frame.text)).toFixed(1)}px)`,
      visibility: frame.text > 0.01 ? 'visible' : 'hidden',
    },
  };
}

// 홈 03 '추천 결과' 장면의 CD 고리 상태와 움직임 (NSU-272, Figma 'CD 카드 시안')
// - 앞 곡은 둥근 틀 카드, 나머지는 장르 색 CD. 카드가 DWELL_MS 보인 뒤 다음 곡으로: 닫힘 → 고리 회전 → 열림
//   (마우스가 카드 위에 있어도 같음). CD를 누르면 그 곡으로 바로 넘어감 (넘어가는 중이면 끝난 뒤)
// - 멈춤 버튼, 또는 키보드 포커스가 고리 안에 있는 동안은 자동으로 넘어가지 않음 (WCAG 2.2.2)
// - 자리와 모습은 requestAnimationFrame으로 transform과 opacity만 직접 바꿈. 앞 곡과 카드에 보일 곡이 바뀔 때만 React 상태를 바꿈
// - 장면에 들어오면 카메라가 다가간 뒤(startMs)부터 셈. 장면을 떠나면 1위가 앞인 처음 모습으로
// - 움직임 줄이기, 960px 이하, 다른 장면이면 돌지 않음 (이때는 고리를 숨기고 글 블록 목록을 보여 줌, track-matching.css)
// active: 추천 결과 장면인지, items: 고리에 올릴 추천 항목, place: ringPlace 결과, startMs: 카메라가 다가가는 시간
export default function useResultRing({ active, items, place, startMs }) {
  const count = items.length;
  const reduce = useReducedMotion();
  const narrow = useSyncExternalStore(subscribeNarrow, narrowNow, notNarrow);
  // ready: 이 화면에서 고리를 돌릴 수 있음(장면과 상관없이). 글 블록은 이 값으로 고리 안내와 목록 중 하나를 보여 줌
  const ready = !reduce && !narrow && Boolean(place) && typeof IntersectionObserver !== 'undefined';
  const running = active && ready;
  // front: 고리 맨 앞 곡, shown: 카드에 글이 보이는 곡 (닫히는 동안은 앞 곡, 돌기 시작하면 다음 곡)
  const [front, setFront] = useState(0);
  const [shown, setShown] = useState(0);
  const [stopped, setStopped] = useState(false);
  const { profiles } = useArtistProfiles(items.map((item) => item.artistId));
  const refs = useRef({ cd: [], spin: [], label: [], shadow: [], name: [], card: null, left: null, right: null, mid: null, glow: null, text: null });
  const placeRef = useRef(place);
  const motionRef = useRef({
    phase: 'rest',
    t0: 0,
    angle: 0,
    from: 0,
    delta: 0,
    target: 0,
    picked: null,
    pending: null,
    stopped: false,
    focused: false,
    running: false,
    // CD마다 돈 각도와 지난 프레임 시각 (카드에 열린 CD가 오른쪽으로 계속 돎)
    spins: [],
    last: 0,
  });

  useEffect(() => {
    placeRef.current = place;
  }, [place]);

  function paint(frame) {
    const now = placeRef.current;
    const m = motionRef.current;
    if (!now) return;
    const r = refs.current;
    for (let k = 0; k < count; k += 1) {
      const s = ringStyles({ index: k, angle: m.angle, count, frame, picked: m.picked, place: now, spin: m.spins[k] ?? 0 });
      if (r.cd[k]) Object.assign(r.cd[k].style, s.cd);
      if (r.spin[k]) Object.assign(r.spin[k].style, s.spin);
      if (r.label[k]) Object.assign(r.label[k].style, s.label);
      if (r.shadow[k]) Object.assign(r.shadow[k].style, s.shadow);
      if (r.name[k]) Object.assign(r.name[k].style, s.name);
    }
    const c = cardStyles(frame);
    for (const key of ['card', 'left', 'right', 'mid', 'glow', 'text']) if (r[key]) Object.assign(r[key].style, c[key]);
  }

  // target 곡으로 넘어가기 시작 (picked: 사용자가 누른 곡이면 그 CD가 커짐)
  function startSwitch(target, picked, now) {
    const m = motionRef.current;
    const next = mod(target, count);
    if (next === frontIndex(m.angle, count)) return;
    const delta = shortestTurn(m.angle, next, count);
    Object.assign(m, { phase: 'closing', t0: now, from: m.angle, delta, target: next, picked: picked ? next : null });
  }

  useEffect(() => {
    if (!running) return undefined;
    const m = motionRef.current;
    Object.assign(m, {
      running: true,
      phase: 'rest',
      t0: performance.now() + startMs,
      picked: null,
      pending: null,
      spins: [],
      last: 0,
    });
    let raf = 0;
    const tick = (now) => {
      let p = 0;
      if (m.phase === 'rest') {
        if (m.pending !== null) {
          startSwitch(m.pending, true, now);
          m.pending = null;
        } else if (!m.stopped && !m.focused && now - m.t0 >= DWELL_MS) {
          startSwitch(frontIndex(m.angle, count) + 1, false, now);
        }
      }
      if (m.phase === 'closing') {
        p = (now - m.t0) / CLOSE_MS;
        if (p >= 1) {
          Object.assign(m, { phase: 'turning', t0: now });
          setShown(m.target);
          p = 0;
        }
      }
      if (m.phase === 'turning') {
        p = (now - m.t0) / turnDuration(m.delta);
        m.angle = m.from + m.delta * switchFrame('turning', p).turn;
        if (p >= 1) {
          Object.assign(m, { phase: 'opening', t0: now, angle: m.target });
          setFront(m.target);
          // 앞으로 온 CD는 카드 안에 들어가 Tab과 화면 읽기에서 빠짐. 그 CD에 포커스가 있었으면 옮김:
          // 키보드로 골랐으면 카드로(그 곡을 읽어 줌), 마우스로 눌러 생긴 포커스면 놓음
          const cd = refs.current.cd[m.target];
          if (cd && cd === document.activeElement) {
            if (cd.matches(':focus-visible')) refs.current.card?.focus({ preventScroll: true });
            else cd.blur();
          }
          p = 0;
        }
      }
      if (m.phase === 'opening') {
        p = (now - m.t0) / OPEN_MS;
        if (p >= 1) Object.assign(m, { phase: 'rest', t0: now, picked: null });
      }
      const frame = switchFrame(m.phase, p, m.picked !== null);
      // 카드에 열린 CD는 오른쪽으로 계속 돎: 글이 나타나는 만큼 빨라지고 닫힐 때 글과 함께 멈춤. 멈춤 버튼을 누르면 서 있음
      const dt = m.last ? Math.min(now - m.last, 100) : 0;
      m.last = now;
      if (!m.stopped && frame.text > 0) {
        const k = frontIndex(m.angle, count);
        m.spins[k] = ((m.spins[k] ?? 0) + (CARD_SPIN * dt * frame.text) / 1000) % 360;
      }
      paint(frame);
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => {
      cancelAnimationFrame(raf);
      // 장면을 떠나면 처음(1위가 앞)으로
      Object.assign(m, { running: false, phase: 'rest', angle: 0, picked: null, pending: null, spins: [], last: 0 });
      setFront(0);
      setShown(0);
    };
    // paint와 startSwitch는 ref만 읽어서 장면이 켜질 때 한 번 건 루프로 충분함
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [running, startMs, count]);

  // CD를 누름: 그 곡으로 바로 넘어감. 넘어가는 중이면 끝난 뒤에
  function pick(k) {
    const m = motionRef.current;
    if (!m.running) return;
    if (m.phase === 'rest') startSwitch(k, true, performance.now());
    else m.pending = k;
  }
  function toggleStop() {
    const m = motionRef.current;
    m.stopped = !m.stopped;
    m.t0 = dwellStart(m.phase, m.t0, performance.now());
    setStopped(m.stopped);
  }
  // 키보드 포커스가 고리 안에 있는 동안은 자동으로 넘어가지 않음 (마우스로 눌러 생긴 포커스는 빼고)
  function focusIn(event) {
    if (event?.target?.matches?.(':focus-visible')) motionRef.current.focused = true;
  }
  function focusOut() {
    const m = motionRef.current;
    m.focused = false;
    m.t0 = dwellStart(m.phase, m.t0, performance.now());
  }
  function bind(key, k) {
    return (el) => {
      if (k === undefined) refs.current[key] = el;
      else refs.current[key][k] = el;
    };
  }

  return { items, place, ready, running, front, shown, stopped, profiles, bind, pick, toggleStop, focusIn, focusOut };
}
