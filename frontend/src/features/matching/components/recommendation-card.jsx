import { useId, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import VerifiedBadge from '../../my-page/components/verified-badge.jsx';
import { describeVerifications } from '../../my-page/verification-badge.js';
import { genreName, genreWave, knownGenres } from '../genre-palette.js';
import {
  availabilityNote,
  cardTags,
  conditionNames,
  orderedReasons,
  similarityText,
  trustSummary,
} from '../recommendation-card.js';
import { playbackText, progressPercent } from '../song-preview.js';

// 추천 곡 카드 하나 (계약 02 §2.1, NSU-90). Figma '아티스트 매칭 · 다시 짠 안'
// 어두운 카드 위에 순위·재생 버튼·제목·아티스트·장르를 두고, 오른쪽 음악 유사도 뒤에만 장르 색 물결을 깐다.
// item: recommendations[] 원소, expanded: 자세히 펼침, onToggle: 펼치기·접기
// genres: 이 아티스트의 장르 코드 (프로필에서, 모르면 []). 색과 장르 표시에만 쓴다
// player: { track, active, playing, position, duration, onToggle } 또는 null (곡 듣기를 쓸 수 없을 때)
export default function RecommendationCard({ item, expanded, onToggle, genres = [], player = null }) {
  const ids = useId();
  const gradientId = `rec-wave-${ids.replace(/[^a-zA-Z0-9_-]/g, '')}`;
  const [imageFailed, setImageFailed] = useState(false);
  const similarity = similarityText(item.matching?.musicSimilarity);
  const note = availabilityNote(item.availability);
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

  return (
    <li
      className={`rec-card${expanded ? ' is-open' : ''}${player?.active ? ' is-active' : ''}`}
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
          <linearGradient id={gradientId}>
            <stop
              offset="0"
              stopColor={wave.from}
            />
            <stop
              offset="1"
              stopColor={wave.to}
            />
          </linearGradient>
        </defs>
        <path
          d="M30 0 C14 26 40 58 18 100 L100 100 L100 0 Z"
          fill={`url(#${gradientId})`}
        />
      </svg>

      <div className="rec-card-head">
        <span
          className="rec-rank"
          aria-label={`${item.rank}위`}
        >
          {String(item.rank).padStart(2, '0')}
        </span>
        {player && (
          <button
            type="button"
            className="rec-play"
            aria-pressed={playing}
            aria-label={`${title} ${playing ? '멈추기' : '듣기'}`}
            onClick={player.onToggle}
          >
            <Icon
              name={playing ? 'pause' : 'play'}
              size={20}
            />
          </button>
        )}
        <div className="rec-title">
          <h3 id={`${ids}-title`}>{title}</h3>
          <p className="rec-artist">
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
            <span>{name}</span>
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
                  {genreName(code)}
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
            className="rec-progress-track"
            role="progressbar"
            aria-label={`${title} 재생 위치`}
            aria-valuemin={0}
            aria-valuemax={Math.round(player.duration)}
            aria-valuenow={Math.round(player.position)}
            aria-valuetext={playbackText(player.position, player.duration)}
          >
            <span style={{ width: `${progressPercent(player.position, player.duration)}%` }} />
          </span>
          <time>{playbackText(player.position, player.duration)}</time>
        </div>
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
