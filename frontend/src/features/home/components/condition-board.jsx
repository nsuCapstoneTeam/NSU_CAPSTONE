import { Fragment, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { AXES, splitOptions } from '../../matching/music-conditions.js';
import { BOARD_STEPS, PHASE_MS, boardFrame, boardTimes, slotState } from '../condition-board-steps.js';
import { SAMPLE_PICKS, SAMPLE_PICK_WORDS, sampleSelection, sampleSentencePieces } from '../matching-sample.js';
import '../../matching/instant-search.css';

const DONE = boardFrame(BOARD_STEPS + 1);
// 칩 [축, 코드] → 고르는 순서 번호
const PICK_INDEX = Object.fromEntries(SAMPLE_PICKS.map(([key, code], i) => [`${key}:${code}`, i]));
const EASE = 'cubic-bezier(0.4, 0, 0.2, 1)';

function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

// el의 가운데·왼쪽 위를 root 기준 좌표로
function placeOf(root, el) {
  const base = root.getBoundingClientRect();
  const box = el.getBoundingClientRect();
  const x = box.left - base.left;
  const y = box.top - base.top;
  return { x, y, cx: x + box.width / 2, cy: y + box.height / 2, w: box.width };
}

// 홈 03 '고른 음악 조건' 장면의 조건판 (NSU-188, Figma '날아가기' 흐름).
// 매칭 화면(NSU-126)과 같은 체크박스 칩을 마우스가 하나씩 누르고, 누른 낱말 조각이 날아가 '찾는 음악' 문장 속 자기 자리에 꽂힙니다.
// - 장면이 켜질 때마다 처음부터 다시. 꺼져 있거나 움직임 줄이기면 다 고른 모습(마우스·날아가는 낱말 없음)
// - 칩은 그림이라 누를 수 없고 화면 읽기에서도 숨김. 고른 조건은 아래 문장으로 읽힘
// - 마우스·낱말·클릭 원은 transform과 opacity만 움직임 (Web Animations, DESIGN.md 10.6)
// startMs: 장면이 켜진 뒤 첫 마우스 움직임까지 기다리는 시간 (무대에서는 판이 펴지는 동안)
export default function ConditionBoard({ active, startMs = 400 }) {
  const [step, setStep] = useState(0);
  const playing = active && !prefersReducedMotion();
  const frame = playing ? boardFrame(step) : DONE;
  const { selection } = sampleSelection(frame.count);
  const pieces = sampleSentencePieces(frame.count);
  const rootRef = useRef(null);
  const cursorRef = useRef(null);
  const tokenRef = useRef(null);
  const rippleRef = useRef(null);

  useEffect(() => {
    if (!active || prefersReducedMotion()) return undefined;
    const timers = boardTimes(startMs).map((t, i) => setTimeout(() => setStep(i + 1), t));
    return () => {
      timers.forEach(clearTimeout);
      setStep(0);
    };
  }, [active, startMs]);

  // 마우스·낱말·클릭 원 옮기기 (칩과 문장 칸의 자리를 재서)
  useLayoutEffect(() => {
    const root = rootRef.current;
    const cursor = cursorRef.current;
    const token = tokenRef.current;
    const ripple = rippleRef.current;
    if (!root || !cursor || !token || !ripple) return;
    const reset = () => [token, ripple].forEach((el) => el.getAnimations().forEach((a) => a.cancel()));
    if (!playing || frame.pick === null) {
      reset();
      cursor.style.opacity = '0';
      token.style.opacity = '0';
      if (frame.phase === 'idle') cursor.style.transform = `translate(${root.clientWidth * 0.75}px, ${root.clientHeight + 24}px)`;
      return;
    }
    const chip = root.querySelector(`[data-pick="${frame.pick}"]`);
    if (!chip) return;
    const box = placeOf(root, chip.querySelector('input') ?? chip);
    const chipAt = placeOf(root, chip);
    cursor.style.opacity = '1';
    cursor.style.transform = `translate(${box.cx - 2}px, ${box.cy - 2}px)`;
    const lifted = `translate(${chipAt.x + 14}px, ${chipAt.y - 26}px)`;
    if (frame.phase === 'move') {
      reset();
      token.style.opacity = '0';
      token.style.transform = `translate(${chipAt.x + 14}px, ${chipAt.y}px)`;
    }
    if (frame.phase === 'lift') {
      ripple.animate(
        [
          { transform: `translate(${box.cx - 20}px, ${box.cy - 20}px) scale(0.2)`, opacity: 0.9 },
          { transform: `translate(${box.cx - 20}px, ${box.cy - 20}px) scale(1)`, opacity: 0 },
        ],
        { duration: 480, easing: 'ease-out' },
      );
      token.animate([{ transform: token.style.transform, opacity: 0 }, { transform: lifted, opacity: 1 }], {
        duration: PHASE_MS.lift,
        easing: EASE,
        fill: 'forwards',
      });
    }
    if (frame.phase === 'fly') {
      const slot = root.querySelector(`[data-slot="${frame.pick}"] .tt-slot-word`);
      if (!slot) return;
      const to = placeOf(root, slot);
      const end = `translate(${to.x - 10}px, ${to.y - 4}px)`;
      const midX = Math.min(Math.max(chipAt.x, to.x) + 140, root.clientWidth - 90);
      const midY = (chipAt.y - 26 + to.y) / 2;
      token.animate(
        [
          { transform: lifted, opacity: 1 },
          { transform: `translate(${midX}px, ${midY}px) rotate(-8deg)`, opacity: 1 },
          { transform: end, opacity: 1 },
        ],
        { duration: PHASE_MS.fly, easing: EASE, fill: 'forwards' },
      );
      token.style.transform = end;
    }
    if (frame.phase === 'land') {
      token.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 160, fill: 'forwards' });
    }
  }, [playing, frame.pick, frame.phase]);

  const word = frame.pick === null ? '' : SAMPLE_PICK_WORDS[frame.pick];

  return (
    <div
      ref={rootRef}
      className="tt-condition-board"
    >
      <div
        className="tt-board-axes"
        aria-hidden="true"
        inert
      >
        {AXES.map((axis) => {
          const { ready } = splitOptions(axis);
          return (
            <div
              key={axis.key}
              className="instant-axis tt-board-axis"
            >
              <p className="tt-board-legend">
                {axis.label}
                <small>{ready.length === 0 ? '준비 중' : axis.multiple ? `${axis.max}개까지` : '하나만'}</small>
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
      <div className={`instant-sentence${pieces.length ? '' : ' is-empty'}`}>
        <span>찾는 음악</span>
        <p>
          {pieces.length === 0 && '조건을 고르면 이 자리에 한 문장으로 들어가요.'}
          {/* 낱말마다 열쇠를 고정해, 앞에 낱말이 끼어들어도 이미 자리 잡은 칸이 다시 그려지지 않게 */}
          {/* 들어오는 낱말은 앞 띄어쓰기와 이음말('또는')까지 칸 안에 넣어, 자리가 0에서 부드럽게 벌어지게 (칸 테두리는 그리지 않음) */}
          {pieces.map((piece, i) => {
            const gap = i === 0 || piece.glue ? '' : ' ';
            return (
              <Fragment key={piece.slot === undefined ? `w-${piece.text}` : `s-${piece.slot}`}>
                {piece.slot === undefined ? (
                  gap + piece.text
                ) : (
                  <span
                    className={`tt-slot is-${slotState(frame, piece.slot)}`}
                    data-slot={piece.slot}
                  >
                    {gap}
                    {piece.lead && <span className="tt-slot-lead">{`${piece.lead} `}</span>}
                    <span className="tt-slot-word">{piece.text}</span>
                  </span>
                )}
              </Fragment>
            );
          })}
        </p>
      </div>
      <div
        className="tt-board-motion"
        aria-hidden="true"
      >
        <span
          ref={rippleRef}
          className="tt-board-ripple"
        />
        <span
          ref={tokenRef}
          className="tt-board-token"
        >
          {word}
        </span>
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
