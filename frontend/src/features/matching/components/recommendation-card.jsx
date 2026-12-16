import { useId, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import VerifiedBadge from '../../my-page/components/verified-badge.jsx';
import { describeVerifications } from '../../my-page/verification-badge.js';
import { genreShortName, genreWave, knownGenres } from '../genre-palette.js';
import {
  availabilityNote,
  cardTags,
  conditionNames,
  orderedReasons,
  similarityText,
  trustSummary,
} from '../recommendation-card.js';
import { playbackText, progressPercent } from '../song-preview.js';
import useMusicMotion from '../use-music-motion.js';

// 추천 곡 카드 하나 (계약 02 §2.1, NSU-90). Figma '아티스트 매칭 · 다시 짠 안'
// 어두운 카드 위에 순위·재생 버튼·제목·아티스트·장르를 두고, 오른쪽 음악 유사도 뒤에만 장르 색 물결을 깐다.
// item: recommendations[] 원소, expanded: 자세히 펼침, onToggle: 펼치기·접기
// genres: 이 아티스트의 장르 코드 (프로필에서, 모르면 []). 색과 장르 표시에만 쓴다
// player: { active, playing, position, duration, viz, level, loading, error, revised, onToggle } 또는 null (곡 듣기를 쓸 수 없을 때)
//   loading: 재생 주소를 받는 중, error: 재생 실패 안내 글, revised: 재생 주소를 받을 때 음원이 바뀐 곡이었는지 (NSU-267)
// save: { saved, pending, onToggle } 관심 아티스트 저장 (NSU-260) 또는 null
// onOpenArtist: 아티스트 이름·사진을 누르면 정보 모달을 엶 (NSU-260) 또는 null
//   viz: 카드 몸통에 깔리는 음파 막대 높이 (song-preview.js waveBars), level(): 지금 들리는 소리 크기 (use-track-player.js)
// 장르 색 물결 (viewBox 0 0 100 100). 가장자리는 세로 100마다 되풀이되는(카드 높이에서 길게 한 번 출렁이는) 곡선이고
// 위아래로 넉넉히 길어서, 듣는 동안 위로 100만큼 옮기기를 되풀이하면 가장자리가 끊김 없이 위로 흐른다 (instant-search.css rec-surf)
const WAVE_SHAPE = (() => {
  const points = [];
  for (let y = -10; y <= 210; y += 2.5) {
    const x = 24 + 9 * Math.sin((2 * Math.PI * y) / 100);
    points.push(`${x.toFixed(2)} ${y}`);
  }
  return `M${points.join(' L')} L100 210 L100 -10 Z`;
})();
// 물결 안의 색: 가로 200마다 장르 두 색이 되풀이되는 띠(x -200~100)를 물결 모양으로 잘라 보인다.
// 듣는 동안 띠를 오른쪽으로 200만큼 옮기기를 되풀이해서 색이 왼쪽에서 오른쪽으로 끊김 없이 흐른다 (rec-wave-tint)
// 멈춰 있을 때 보이는 구간(x 15~100)은 왼쪽이 from, 오른쪽이 to라서 예전 물결과 같아 보인다
const TINT = { x: -200, width: 300 };
const TINT_STOPS = [
  [0, 'from'],
  [1 / 3, 'to'],
  [2 / 3, 'from'],
  [1, 'to'],
];

export default function RecommendationCard({ item, expanded, onToggle, genres = [], player = null, save = null, onOpenArtist = null }) {
  const ids = useId();
  const svgId = ids.replace(/[^a-zA-Z0-9_-]/g, '');
  const gradientId = `rec-wave-${svgId}`;
  const clipId = `rec-clip-${svgId}`;
  const [imageFailed, setImageFailed] = useState(false);
  const similarity = similarityText(item.matching?.musicSimilarity);
  // 재생 주소를 받을 때 음원이 바뀌었으면 목록의 값 대신 그 값으로 안내 (계약 02 §2.5)
  const note = availabilityNote(player?.revised ? 'MUSIC_REVISED' : item.availability);
  const reasons = orderedReasons(item.matching?.reasons);
  const conditions = conditionNames(item.eligibility?.passedConditions);
  const trust = trustSummary(item.trustProfile);
  const tags = cardTags(item);
  const badge = describeVerifications(item.trustProfile?.verifications ?? []);
  const name = item.artist?.name || '이름 없는 아티스트';
  const title = item.music?.title || '제목 없는 곡';
  const shownGenres = knownGenres(genres);
  const wave = genreWave(shownGenres);
  const image = !imageFailed && typeof item.artist?.profileImageUrl === 'string' ? item.artist.profileImageUrl : null;
  const playing = Boolean(player?.active && player.playing);
  const vizRef = useRef(null);
  useMusicMotion({ playing, level: player?.level, barsRef: vizRef });
  const avatar = (
    <span
      className="rec-avatar"
      aria-hidden="true"
    >
      {image ? (
        <img
          src={image}
          alt=""
          onError={() => setImageFailed(true)}
        />
      ) : (
        name.slice(0, 1)
      )}
    </span>
  );

  return (
    <li
      className={`rec-card${expanded ? ' is-open' : ''}${player?.active ? ' is-active' : ''}${playing ? ' is-playing' : ''}`}
      style={{ '--wave-from': wave.from, '--wave-to': wave.to }}
    >
      <div className="rec-card-top">
      <svg
        className="rec-wave"
        viewBox="0 0 100 100"
        preserveAspectRatio="none"
        aria-hidden="true"
      >
        <defs>
          <linearGradient
            id={gradientId}
            gradientUnits="userSpaceOnUse"
            x1={TINT.x}
            x2={TINT.x + TINT.width}
            y1="0"
            y2="0"
          >
            {TINT_STOPS.map(([offset, key]) => (
              <stop
                key={offset}
                offset={offset}
                stopColor={wave[key]}
              />
            ))}
          </linearGradient>
          <clipPath id={clipId}>
            <path d={WAVE_SHAPE} />
          </clipPath>
        </defs>
        {/* 물결: 듣는 동안 가장자리는 위로 흐르고(rec-wave-surf), 안의 색은 오른쪽으로 흐른다(rec-wave-tint). transform만 움직임 */}
        <g className="rec-wave-surf">
          <g clipPath={`url(#${clipId})`}>
            <g className="rec-wave-tint">
              <rect
                x={TINT.x}
                y="-10"
                width={TINT.width}
                height="220"
                fill={`url(#${gradientId})`}
              />
            </g>
          </g>
        </g>
      </svg>

      {/* 카드 몸통의 음파: 재생하는 동안 가운데부터 퍼지며 움직인다 (꾸밈, 실제 음원 분석 아님)
          체험 모드는 박자 소리의 크기, 서버 모드는 재생 위치로 만든 박자 모양을 따른다 (NSU-269) */}
      {player?.active && (
        <span
          className="rec-viz"
          ref={vizRef}
          aria-hidden="true"
        >
          {player.viz.map((height, index) => (
            <span
              key={index}
              style={{ '--h': height }}
            />
          ))}
        </span>
      )}

      <div className="rec-card-head">
        <span className="rec-rank">
          <span aria-hidden="true">{String(item.rank).padStart(2, '0')}</span>
          <span className="rec-sr-only">{item.rank}위</span>
        </span>
        {player && (
          <button
            type="button"
            className="rec-play"
            aria-pressed={playing}
            aria-busy={player.loading || undefined}
            aria-label={`${title} 듣기`}
            onClick={player.onToggle}
          >
            <Icon
              name={playing ? 'pause' : 'play'}
              size={20}
            />
          </button>
        )}
        <div className="rec-title">
          {/* tabIndex -1: [더 보기] 뒤 새로 나온 첫 곡으로 포커스를 옮길 때 (NSU-266). Tab 순서에는 들어가지 않음 */}
          <h3
            id={`${ids}-title`}
            tabIndex={-1}
          >
            {title}
          </h3>
          <p className="rec-artist">
            {onOpenArtist ? (
              <button
                type="button"
                className="rec-artist-open"
                aria-haspopup="dialog"
                aria-label={`${name} 아티스트 정보 보기`}
                onClick={onOpenArtist}
              >
                {avatar}
                <span>{name}</span>
              </button>
            ) : (
              <>
                {avatar}
                <span>{name}</span>
              </>
            )}
            <VerifiedBadge
              badgeItems={badge.badgeItems}
              listItems={badge.listItems}
              size={16}
            />
            {item.isNewArtist && <span className="rec-new">신규</span>}
          </p>
          {(shownGenres.length > 0 || tags.length > 0) && (
            <ul
              className="rec-tags"
              aria-label="아티스트 장르와 신뢰 정보 요약"
            >
              {shownGenres.map((code) => (
                <li
                  key={code}
                  className="is-genre"
                >
                  <span
                    className="rec-genre-dot"
                    style={{ background: `var(--genre-${code.toLowerCase()})` }}
                    aria-hidden="true"
                  />
                  {genreShortName(code)}
                </li>
              ))}
              {tags.map((tag) => (
                <li
                  key={tag.text}
                  className={tag.tone === 'risk' ? 'is-risk' : undefined}
                >
                  {tag.text}
                </li>
              ))}
            </ul>
          )}
        </div>
        <div className="rec-score">
          {similarity !== null && (
            <p className="rec-similarity">
              <span>음악 유사도</span>
              <strong>{similarity}</strong>
            </p>
          )}
          {save && (
            <button
              type="button"
              className="rec-save"
              aria-pressed={save.saved}
              aria-label={`${name} 관심 아티스트 저장`}
              disabled={save.pending}
              onClick={save.onToggle}
            >
              <Icon
                name="bookmark"
                size={16}
              />
              {save.saved ? '저장됨' : '저장'}
            </button>
          )}
          <button
            type="button"
            className="rec-toggle"
            aria-expanded={expanded}
            aria-controls={`${ids}-detail`}
            aria-describedby={`${ids}-title`}
            onClick={onToggle}
          >
            {expanded ? '접기' : '자세히'}
            <Icon
              name="chevron-down"
              size={16}
            />
          </button>
        </div>
      </div>

      {player?.active && (
        <div className="rec-progress">
          <span
            className="rec-seek"
            role="progressbar"
            aria-label={`${title} 재생 위치`}
            aria-valuemin={0}
            aria-valuemax={Math.round(player.duration)}
            aria-valuenow={Math.round(player.position)}
            aria-valuetext={playbackText(player.position, player.duration)}
          >
            <span style={{ transform: `scaleX(${progressPercent(player.position, player.duration) / 100})` }} />
          </span>
          <time>{player.loading ? '곡을 불러오는 중' : playbackText(player.position, player.duration)}</time>
        </div>
      )}
      {player?.error && (
        <p
          className="rec-play-error"
          role="alert"
        >
          {player.error}
        </p>
      )}

      </div>

      {note && (
        <p className="rec-note">
          <Icon
            name="info"
            size={16}
          />
          {note}
        </p>
      )}

      <div
        id={`${ids}-detail`}
        className="rec-detail"
        hidden={!expanded}
      >
        {reasons.length > 0 && (
          <section>
            <h4>추천 이유</h4>
            <dl className="rec-reasons">
              {reasons.map((reason) => (
                <div key={`${reason.item}-${reason.index}`}>
                  <dt>{reason.name}</dt>
                  <dd>{reason.text}</dd>
                </div>
              ))}
            </dl>
          </section>
        )}
        {conditions.length > 0 && (
          <section>
            <h4>통과한 필수 조건</h4>
            <ul className="rec-conditions">
              {conditions.map((text) => (
                <li key={text}>{text}</li>
              ))}
            </ul>
          </section>
        )}
        <section>
          <h4>신뢰 정보</h4>
          <ul className="rec-trust">
            <li>{trust.reliability}</li>
            <li>{trust.activity}</li>
            {trust.risks.map((text) => (
              <li
                key={text}
                className="is-risk"
              >
                {text}
              </li>
            ))}
          </ul>
        </section>
      </div>
    </li>
  );
}
