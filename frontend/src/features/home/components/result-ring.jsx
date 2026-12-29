import { useState } from 'react';
import { genreShortName, genreWave, knownGenres } from '../../matching/genre-palette.js';
import { CARD_DROP, CARD_HEIGHT, CARD_WIDTH, CD_SIZE } from '../result-ring.js';
import { CD_LABEL_RADIUS, CD_PLANE, CD_RADIUS } from '../turntable-scenes.js';

const colorsOf = (profiles, item) => genreWave(profiles[item.artistId]?.profile?.genres ?? []);

// 가운데 원판의 둥근 띠(구멍 뚫린 원). 원판 좌표, 반지름 r과 구멍 반지름 hole
const ringPath = (r, hole) =>
  `M${r} 0A${r} ${r} 0 1 0 ${-r} 0A${r} ${r} 0 1 0 ${r} 0ZM${hole} 0A${hole} ${hole} 0 1 0 ${-hole} 0A${hole} ${hole} 0 1 0 ${hole} 0Z`;
const DISC = ringPath(CD_RADIUS, CD_LABEL_RADIUS);

// 턴테이블 가운데 유리 CD에 앞 카드 곡의 장르 색을 입힘 (NSU-272). turntable-layer.jsx의 레코드판 그림 위, 파형 아래에 겹침
// 곡이 바뀌면 새 색 원판이 가운데 라벨에서 돌며 퍼져 나와 원판을 덮고(잉크가 번지듯), 그 뒤 이전 색이 사라짐
// 새 원판을 위에, 이전 원판을 아래에 두고 CSS 키프레임(transform, opacity)으로 움직임. 고리가 돌지 않을 때는 모두 숨김
export function RecordTint({ ring }) {
  const { items, running, shown, profiles } = ring;
  // 지금 곡과 바로 전 곡 (shown이 바뀐 렌더에서 바로 갱신)
  const [tint, setTint] = useState({ cur: shown, prev: null });
  if (tint.cur !== shown) setTint({ cur: shown, prev: tint.cur });
  const layers = [
    tint.prev != null && tint.prev !== tint.cur && { k: tint.prev, role: 'is-prev' },
    { k: tint.cur, role: 'is-cur' },
  ].filter(Boolean);
  return (
    <svg
      className={`tt-art tt-record-tint${running ? ' is-on' : ''}`}
      viewBox="0 0 500 700"
      aria-hidden="true"
    >
      <defs>
        {items.map((item, k) => {
          const wave = colorsOf(profiles, item);
          return (
            <linearGradient
              key={item.musicId}
              id={`tt-record-tint-${k}`}
              gradientUnits="userSpaceOnUse"
              x1={-CD_RADIUS}
              y1={-CD_RADIUS}
              x2={CD_RADIUS}
              y2={CD_RADIUS}
            >
              <stop
                offset="0"
                stopColor={wave.from}
              />
              <stop
                offset="1"
                stopColor={wave.to}
              />
            </linearGradient>
          );
        })}
      </defs>
      <g transform={`matrix(${CD_PLANE.join(' ')})`}>
        {layers.map(({ k, role }) => (
          <path
            key={`${role}-${items[k].musicId}`}
            className={`tt-record-tint-disc ${role}`}
            d={DISC}
            fill={`url(#tt-record-tint-${k})`}
            fillRule="evenodd"
          />
        ))}
      </g>
    </svg>
  );
}

// 추천 결과 장면의 CD 고리 (NSU-272, Figma '홈 03 추천 결과 · CD 카드 시안')
// 상위 곡을 장르 색 CD로 턴테이블 둘레에 놓고(가운데 라벨에 순위, 아래 이름표에 곡 이름과 음악 유사도),
// 앞에 온 곡은 둥근 틀 카드로 연다: 곡 이름, 아티스트와 장르, 한 줄 이유, 음악 유사도, 매칭 화면 링크.
// 자리와 움직임은 useResultRing이 requestAnimationFrame으로 그림(여기서는 transform을 쓰지 않음)
// - CD는 버튼: 누르면 그 곡이 카드로 열림. 앞 곡의 CD는 카드 안에 있어 Tab에서 뺌
// - 멈춤 버튼으로 자동 넘김을 멈추고 다시 돌림
// - 돌지 않을 때(다른 장면, 움직임 줄이기, 좁은 화면)는 숨기고 누를 수 없음
// onOpenMatching: '매칭 화면에서 보기'
export default function ResultRing({ ring, onOpenMatching }) {
  const { items, place, running, front, shown, stopped, profiles, bind, pick, toggleStop, focusIn, focusOut } = ring;
  const cdColors = (item) => {
    const wave = colorsOf(profiles, item);
    return { '--cd-from': wave.from, '--cd-to': wave.to };
  };
  const card = items[shown];
  const cardGenre = knownGenres(profiles[card.artistId]?.profile?.genres ?? [])[0];
  const passed = card.eligibility?.passedConditions?.length ?? 0;
  const similarity = card.matching?.musicSimilarity;
  return (
    <div
      className="tt-ring"
      style={
        place
          ? {
              '--ring-x': `${place.cx}px`,
              '--ring-y': `${place.cy}px`,
              '--ring-front': `${place.cy + place.ry + CARD_DROP}px`,
              '--ring-rx': `${place.rx}px`,
              '--ring-ry': `${place.ry}px`,
              '--cd-size': `${CD_SIZE}px`,
              '--card-w': `${CARD_WIDTH}px`,
              '--card-h': `${CARD_HEIGHT}px`,
            }
          : undefined
      }
      role="group"
      aria-label={`추천 곡 1~${items.length}위`}
      aria-hidden={running ? undefined : 'true'}
      inert={!running}
      onFocus={focusIn}
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) focusOut();
      }}
    >
      {/* 궤도: 턴테이블 바닥과 같은 기울기의 점선과 흐린 띠 */}
      <span
        className="tt-ring-orbit"
        aria-hidden="true"
      />
      {items.map((item, k) => {
        const isFront = k === front;
        const score = item.matching?.musicSimilarity;
        return (
          <div
            key={item.musicId}
            className="tt-cd-item"
          >
            <span
              ref={bind('shadow', k)}
              className="tt-cd-shadow"
              aria-hidden="true"
            />
            <button
              ref={bind('cd', k)}
              type="button"
              className="tt-cd"
              style={cdColors(item)}
              tabIndex={isFront ? -1 : undefined}
              aria-hidden={isFront ? 'true' : undefined}
              aria-label={`${item.rank}위 ${item.music.title}${score == null ? '' : ` ${score}점`}, 카드로 보기`}
              onClick={() => pick(k)}
            >
              <span
                ref={bind('spin', k)}
                className="tt-cd-spin"
              />
              <span
                ref={bind('label', k)}
                className="tt-cd-label"
              >
                {item.rank}
              </span>
            </button>
            <span
              ref={bind('name', k)}
              className="tt-cd-name"
              aria-hidden="true"
            >
              {item.music.title}
              {score != null && <b>{score}</b>}
            </span>
          </div>
        );
      })}

      {/* 앞자리 카드: 둥근 끝 두 개와 가운데 띠로 만든 틀. 열린 만큼 끝이 벌어지고 띠가 늘어남 */}
      <div
        ref={bind('card')}
        className="tt-card"
        tabIndex={-1}
        role="group"
        aria-label={`${card.rank}위 ${card.music.title}`}
      >
        <div className="tt-card-shape">
          <span
            ref={bind('left')}
            className="tt-card-cap"
          />
          <span
            ref={bind('mid')}
            className="tt-card-mid"
          />
          <span
            ref={bind('right')}
            className="tt-card-cap"
          />
        </div>
        <span
          ref={bind('glow')}
          className="tt-card-glow"
          style={cdColors(card)}
        />
        <div
          ref={bind('text')}
          className="tt-card-text"
        >
          <span className="tt-card-rank">{String(card.rank).padStart(2, '0')}</span>
          <h4 className="tt-card-title">{card.music.title}</h4>
          <p className="tt-card-meta">
            {card.artist?.name}
            {cardGenre && <span className="tt-card-genre">{genreShortName(cardGenre)}</span>}
          </p>
          {passed > 0 && <p className="tt-card-reason">필수 조건 {passed}개 모두 통과</p>}
          <p className="tt-card-score">
            <span>음악 유사도</span>
            {similarity != null && <strong>{similarity}</strong>}
            <button
              type="button"
              className="tt-card-link"
              onClick={onOpenMatching}
            >
              매칭 화면에서 보기
            </button>
          </p>
        </div>
      </div>

      <button
        type="button"
        className="tt-ring-stop"
        onClick={toggleStop}
      >
        <span
          className={`tt-ring-stop-icon${stopped ? ' is-play' : ''}`}
          aria-hidden="true"
        />
        {stopped ? '다시 돌리기' : '멈춤'}
      </button>
    </div>
  );
}
