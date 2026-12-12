import { Fragment, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { AXES } from '../../matching/music-conditions.js';
import { BOARD_STEPS, PHASE_MS, boardFrame, boardTimes, staffCount, staffOffset } from '../condition-board-steps.js';
import { SAMPLE_PICKS, sampleSelection, sampleSentencePieces } from '../matching-sample.js';
import '../../matching/instant-search.css';
import useReducedMotion from '../../../hooks/use-reduced-motion.js';

const DONE = boardFrame(BOARD_STEPS + 3);
// 칩 [축, 코드] → 고르는 순서 번호
const PICK_INDEX = Object.fromEntries(SAMPLE_PICKS.map(([key, code], i) => [`${key}:${code}`, i]));
const FULL_SENTENCE = sampleSentencePieces(SAMPLE_PICKS.length);
const EASE = 'cubic-bezier(0.4, 0, 0.2, 1)';

// 음표 모양 (24×32 그림을 30×40으로). 고른 순서대로 돌려 쓰고, 색은 CSS --note-0~4 (CD 빛: 파랑 → 보라 → 분홍)
const HEAD = <ellipse cx="8" cy="26" rx="7" ry="5" transform="rotate(-20 8 26)" />;
const STEM = <rect x="13" y="3" width="2.4" height="23" rx="1" />;
const flag = (y) => <path d={`M15.4 ${y} C 18 ${y + 4.5} 23.5 ${y + 6} 21 ${y + 14} C 20.6 ${y + 9.5} 18.2 ${y + 7.8} 15.4 ${y + 7.4} Z`} />;
const NOTE_SHAPES = [
  <>{HEAD}{STEM}</>,
  <>{HEAD}{STEM}{flag(3)}</>,
  <>
    <ellipse className="is-hollow" cx="8" cy="26" rx="6.2" ry="4.2" transform="rotate(-20 8 26)" />
    {STEM}
  </>,
  <>{HEAD}{STEM}{flag(3)}{flag(9)}</>,
  <>{HEAD}{STEM}<circle cx="20" cy="27" r="2.2" /></>,
];
const NOTE_W = 30;
const NOTE_H = 40;
// 오선 위 음표 높낮이 (가운데 줄 기준 px). 음표 머리가 아래에 있어 가운데보다 조금 위에 놓음
const PITCH = [5, -8, 3, -12, -3];
const STAFF_GAP = 10;

// el을 root 기준 좌표로. 무대 조건판은 배율(scale)을 걸어 그리므로 화면 px를 root 안 px로 되돌림
function placeOf(root, el) {
  const base = root.getBoundingClientRect();
  const box = el.getBoundingClientRect();
  const s = root.offsetWidth ? base.width / root.offsetWidth : 1;
  const x = (box.left - base.left) / s;
  const y = (box.top - base.top) / s;
  const w = box.width / s;
  const h = box.height / s;
  return { x, y, w, h, cx: x + w / 2, cy: y + h / 2 };
}
// 페이지가 열린 뒤 start ms부터 지난 시간 (msSince(0)은 지금 시각)
const msSince = (start) => performance.now() - start;
const at = (x, y, deg = 0) => `translate(${x - NOTE_W / 2}px, ${y - NOTE_H / 2}px) rotate(${deg}deg)`;

// 오선에 모인 음표가 판 가운데를 축으로 원으로 퍼졌다가, 시계 방향으로 돌며 가운데로 모이는 길 (키프레임)
function gatherPath(from, center, index, total, radius) {
  const ring = -Math.PI / 2 + (index / total) * Math.PI * 2;
  const frames = [{ transform: at(from.x, from.y), opacity: 1, offset: 0 }];
  const spread = 0.3;
  frames.push({ transform: at(center.x + radius * Math.cos(ring), center.y + radius * Math.sin(ring), -6), opacity: 1, offset: spread });
  const turns = 14;
  for (let i = 1; i <= turns; i += 1) {
    const t = i / turns;
    const angle = ring + t * Math.PI * 1.6;
    const r = radius * (1 - t);
    frames.push({
      transform: at(center.x + r * Math.cos(angle), center.y + r * Math.sin(angle), -6 - t * 40),
      opacity: t > 0.85 ? 0.25 : 1,
      offset: spread + (1 - spread) * t,
    });
  }
  frames[frames.length - 1].opacity = 0;
  return frames;
}

// 홈 03 '고른 음악 조건' 장면의 조건판 (NSU-188, Figma '음표 모아 돌리기' 흐름).
// 매칭 화면(NSU-126)과 같은 체크박스 칩을 마우스가 하나씩 누르면, 그 조건이 음표가 되어 아래 오선에 날아가 모입니다.
// 다 고르면 음표들이 함께 시계 방향으로 돌며 판 가운데로 모이고, 그 자리에서 문장이 나와 아래 자리로 내려갑니다.
// 문장 속 고른 낱말은 자기 음표 색(글자용으로 조금 진하게)으로 보입니다.
// - 장면이 켜질 때마다 처음부터 다시. 꺼져 있거나 움직임 줄이기면 다 고른 모습(문장만, 음표·마우스 없음)
// - 칩·오선·음표는 그림이라 화면 읽기에서 숨김. 고른 조건은 완성 문장으로 읽힘
// - 움직임은 transform과 opacity만 씀 (오선 위 자리 옮김은 CSS transition, 돌며 모임·문장 등장은 Web Animations)
// startMs: 장면이 켜진 뒤 첫 마우스 움직임까지 기다리는 시간 (무대에서는 판이 펴지는 동안)
export default function ConditionBoard({ active, startMs = 400 }) {
  const [step, setStep] = useState(0);
  // 움직임 줄이기: 시연 중에 켜도 바로 멈추고 완성 문장만 보임. 끄면 처음부터 다시
  const reduce = useReducedMotion();
  const playing = active && !reduce;
  // 판의 크기 (보이지 않는 사본은 0). 판이 나타나거나 크기가 바뀌면 지금 단계의 자리를 다시 잼
  const [boardWidth, setBoardWidth] = useState(0);
  const frame = playing ? boardFrame(step) : DONE;
  const { selection } = sampleSelection(frame.count);
  const showSentence = frame.phase === 'reveal' || frame.phase === 'done';
  const { onStaff, spread } = staffCount(frame);
  const rootRef = useRef(null);
  const cursorRef = useRef(null);
  const rippleRef = useRef(null);
  const noteRefs = useRef([]);
  const sentenceRef = useRef(null);
  // 지금 단계가 시작된 시각. 판 크기가 바뀌어 자리를 다시 잴 때 움직임을 처음부터가 아니라 지난 시간만큼 이어서 보임
  const phaseStartRef = useRef(0);

  useEffect(() => {
    if (!playing) return undefined;
    const timers = boardTimes(startMs).map((t, i) => setTimeout(() => setStep(i + 1), t));
    return () => {
      timers.forEach(clearTimeout);
      setStep(0);
    };
  }, [playing, startMs]);

  useEffect(() => {
    const root = rootRef.current;
    if (!root || !('ResizeObserver' in window)) return undefined;
    const observer = new ResizeObserver(([entry]) => setBoardWidth(Math.round(entry.contentRect.width)));
    observer.observe(root);
    return () => observer.disconnect();
  }, []);

  useLayoutEffect(() => {
    phaseStartRef.current = msSince(0);
  }, [step]);

  // 마우스·음표·클릭 원·문장 옮기기 (칩과 오선의 자리를 재서)
  useLayoutEffect(() => {
    const root = rootRef.current;
    const cursor = cursorRef.current;
    const ripple = rippleRef.current;
    const notes = noteRefs.current.filter(Boolean);
    if (!root || !cursor || !ripple) return;
    const stopAll = () =>
      [ripple, sentenceRef.current, ...notes].filter(Boolean).forEach((el) => el.getAnimations().forEach((a) => a.cancel()));
    const hideNotes = () => notes.forEach((el) => { el.style.opacity = '0'; });
    // 키프레임 움직임을 새로 걸되, 같은 단계를 다시 그리는 경우(판 크기 바뀜)는 앞 움직임을 지우고 지난 시간만큼 앞으로 감
    const elapsed = msSince(phaseStartRef.current);
    const play = (el, frames, options) => {
      el.getAnimations().forEach((a) => a.cancel());
      const animation = el.animate(frames, options);
      animation.currentTime = Math.min(elapsed, options.duration);
      return animation;
    };
    if (!playing || frame.phase === 'idle' || frame.phase === 'done') {
      stopAll();
      hideNotes();
      cursor.style.opacity = '0';
      if (frame.phase === 'idle') cursor.style.transform = `translate(${root.clientWidth * 0.75}px, ${root.clientHeight + 24}px)`;
      return;
    }
    // 숨은 사본(좁은 화면의 무대, 넓은 화면의 글 블록 안 판)은 크기가 0이라 자리를 재지 않음. 보이게 되면 boardWidth로 다시 잼
    if (!boardWidth) return;
    const center = { x: root.clientWidth / 2, y: root.clientHeight / 2 };
    if (frame.phase === 'gather') {
      cursor.style.opacity = '0';
      const staff = root.querySelector('.tt-board-staff');
      if (!staff) return;
      const lines = placeOf(root, staff);
      const radius = Math.min(150, center.y - 40);
      notes.forEach((el, k) => {
        const from = { x: lines.cx + staffOffset(k, notes.length, lines.w), y: lines.y + STAFF_GAP * 2 + PITCH[k % PITCH.length] - 12 };
        play(el, gatherPath(from, center, k, notes.length, radius), { duration: PHASE_MS.gather, easing: 'linear', fill: 'forwards' });
      });
      return;
    }
    if (frame.phase === 'reveal') {
      // 돌며 모인 음표의 움직임(fill: forwards)을 지워야 opacity 0이 먹어 문장과 겹치지 않음
      notes.forEach((el) => el.getAnimations().forEach((a) => a.cancel()));
      hideNotes();
      const box = sentenceRef.current;
      if (!box) return;
      const p = placeOf(root, box);
      const dx = center.x - p.cx;
      const dy = center.y - p.cy;
      play(
        box,
        [
          { transform: `translate(${dx}px, ${dy}px) scale(0.4)`, opacity: 0 },
          { transform: `translate(${dx}px, ${dy}px) scale(1)`, opacity: 1, offset: 0.25 },
          { transform: `translate(${dx}px, ${dy}px) scale(1)`, opacity: 1, offset: 0.65 },
          { transform: 'translate(0, 0) scale(1)', opacity: 1 },
        ],
        { duration: PHASE_MS.reveal - 100, easing: EASE },
      );
      return;
    }
    // 고르는 중: 오선 위 음표, 지금 음표, 마우스
    const chip = root.querySelector(`[data-pick="${frame.pick}"]`);
    const staff = root.querySelector('.tt-board-staff');
    if (!chip || !staff) return;
    const box = placeOf(root, chip.querySelector('input') ?? chip);
    const chipAt = placeOf(root, chip);
    const lines = placeOf(root, staff);
    const slot = (k) => ({ x: lines.cx + staffOffset(k, spread, lines.w), y: lines.y + STAFF_GAP * 2 + PITCH[k % PITCH.length] - 12 });
    cursor.style.opacity = '1';
    cursor.style.transform = `translate(${box.cx - 2}px, ${box.cy - 2}px)`;
    notes.forEach((el, k) => {
      if (k < onStaff) {
        const s = slot(k);
        el.style.transform = at(s.x, s.y);
        el.style.opacity = '1';
      } else if (k === frame.pick && frame.phase !== 'move') {
        const s = frame.phase === 'lift' ? { x: chipAt.cx + 8, y: chipAt.y - 24 } : slot(k);
        el.style.transform = at(s.x, s.y, frame.phase === 'lift' ? -10 : 0);
        el.style.opacity = '1';
      } else {
        const c = placeOf(root, root.querySelector(`[data-pick="${k}"]`) ?? chip);
        el.style.transform = at(c.cx, c.cy);
        el.style.opacity = '0';
      }
    });
    if (frame.phase === 'lift') {
      play(
        ripple,
        [
          { transform: `translate(${box.cx - 20}px, ${box.cy - 20}px) scale(0.2)`, opacity: 0.9 },
          { transform: `translate(${box.cx - 20}px, ${box.cy - 20}px) scale(1)`, opacity: 0 },
        ],
        { duration: 480, easing: 'ease-out' },
      );
    }
  }, [playing, frame.pick, frame.phase, onStaff, spread, boardWidth]);

  return (
    <div
      ref={rootRef}
      className={`tt-condition-board${frame.phase === 'gather' || frame.phase === 'reveal' ? ' is-gathering' : ''}`}
    >
      <div
        className="tt-board-axes"
        aria-hidden="true"
        inert
      >
        {/* 홈은 넓힌 범위를 보여 줌: 매칭 화면의 '준비 중'(NOT_READY)과 상관없이 모든 선택지를 그림 (NSU-259로 모두 열림) */}
        {AXES.map((axis) => {
          const ready = axis.options;
          return (
            <div
              key={axis.key}
              className="instant-axis tt-board-axis"
            >
              <p className="tt-board-legend">
                {axis.label}
                <small>{axis.multiple ? `${axis.max}개까지` : '하나만'}</small>
              </p>
              {ready.length > 0 && (
                <div className="instant-chips">
                  {ready.map(([code, name]) => {
                    const chosen = axis.multiple ? selection[axis.key].includes(code) : selection[axis.key] === code;
                    return (
                      <label
                        key={code}
                        className="instant-chip"
                        data-pick={PICK_INDEX[`${axis.key}:${code}`]}
                      >
                        <input
                          type="checkbox"
                          checked={chosen}
                          readOnly
                          tabIndex={-1}
                        />
                        {name}
                      </label>
                    );
                  })}
                </div>
              )}
            </div>
          );
        })}
      </div>
      <div className="tt-board-tray">
        {showSentence ? (
          <div
            ref={sentenceRef}
            className="instant-sentence tt-board-sentence"
          >
            <span>찾는 음악</span>
            {/* 고른 낱말은 자기 음표 색으로 ('또는' 같은 이음말은 문장 색) */}
            <p>
              {FULL_SENTENCE.map((piece, i) => (
                <Fragment key={piece.slot === undefined ? `w-${piece.text}` : `s-${piece.slot}`}>
                  {i === 0 || piece.glue ? '' : ' '}
                  {piece.lead ? `${piece.lead} ` : ''}
                  {piece.slot === undefined ? (
                    piece.text
                  ) : (
                    <b className={`tt-note-word is-note-${piece.slot % NOTE_SHAPES.length}`}>{piece.text}</b>
                  )}
                </Fragment>
              ))}
            </p>
          </div>
        ) : (
          <div
            className="tt-board-staff-box"
            aria-hidden="true"
          >
            <span>고른 조건</span>
            <svg
              className="tt-board-staff"
              viewBox="0 0 100 41"
              preserveAspectRatio="none"
            >
              {[0, 1, 2, 3, 4].map((l) => (
                <line
                  key={l}
                  x1="0"
                  x2="100"
                  y1={l * STAFF_GAP + 0.5}
                  y2={l * STAFF_GAP + 0.5}
                />
              ))}
            </svg>
          </div>
        )}
      </div>
      <div
        className="tt-board-motion"
        aria-hidden="true"
      >
        <span
          ref={rippleRef}
          className="tt-board-ripple"
        />
        {SAMPLE_PICKS.map(([key, code], k) => (
          <svg
            key={`${key}-${code}`}
            ref={(el) => {
              noteRefs.current[k] = el;
            }}
            className={`tt-board-note is-note-${k % NOTE_SHAPES.length}`}
            viewBox="0 0 24 32"
            width={NOTE_W}
            height={NOTE_H}
          >
            {NOTE_SHAPES[k % NOTE_SHAPES.length]}
          </svg>
        ))}
        <svg
          ref={cursorRef}
          className="tt-board-cursor"
          viewBox="0 0 16 22"
          width="16"
          height="22"
        >
          <path d="M1 1 L1 18 L5.4 14 L8.4 20.6 L11.2 19.4 L8.3 12.9 L14 12.9 Z" />
        </svg>
      </div>
    </div>
  );
}
