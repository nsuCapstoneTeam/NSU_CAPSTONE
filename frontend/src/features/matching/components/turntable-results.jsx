import { useEffect, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import VerifiedBadge from '../../my-page/components/verified-badge.jsx';
import { describeVerifications } from '../../my-page/verification-badge.js';
import { GENRE_COLORS, genreShortName, knownGenres } from '../genre-palette.js';
import {
  FIRST_PAGE,
  availabilityNote,
  cardTags,
  conditionNames,
  orderedReasons,
  similarityText,
  trustSummary,
} from '../recommendation-card.js';
import { zoneColors } from '../condition-style.js';
import { playbackText, previewTrackOf, streamTrackOf } from '../song-preview.js';
import { useArtistProfiles } from '../use-artist-profiles.js';
import useTrackPlayer from '../use-track-player.js';
import ArtistModal from './artist-modal.jsx';
import GlassCd from './glass-cd.jsx';

// 추천 결과: 턴테이블 + 곡 목록 (NSU-277, Figma '매칭 결과 후보' A)
// 고른 조건으로 만든 유리 CD가 왼쪽 턴테이블이 되고, 오른쪽 목록에서 고른 곡이 CD에 올라가 재생된다.
// 곡 정보, 음악 유사도, 추천 이유, 필수 조건, 신뢰 정보, 아티스트 정보, 저장, 더보기는 결과 카드(NSU-90)와 같은 값을 쓴다.
// items: recommendations[] (rank 오름차순), selection: 검색한 조건 (CD 색)
// playback: 'demo' · 'stream' · null, fetchAudioUrl: 'stream'일 때 재생 주소 받기
// savedArtists: 관심 아티스트 (NSU-260), offer: 정보 창의 섭외 요청 (NSU-265), showTrustLink: 확인 항목 화면 링크
export default function TurntableResults({
  items,
  selection,
  playback = null,
  fetchAudioUrl = null,
  savedArtists = null,
  offer = null,
  showTrustLink = false,
}) {
  const [showAll, setShowAll] = useState(false);
  const [currentId, setCurrentId] = useState(items[0]?.musicId ?? null);
  const [artistItem, setArtistItem] = useState(null);
  const [announce, setAnnounce] = useState('');
  const player = useTrackPlayer();
  const deckRef = useRef(null);
  const listRef = useRef(null);
  const focusMore = useRef(false);
  const shown = showAll ? items : items.slice(0, FIRST_PAGE);
  const rest = items.length - shown.length;
  const { profiles, retry } = useArtistProfiles(shown.map((item) => item.artistId));
  const current = items.find((item) => item.musicId === currentId) ?? items[0];

  const trackOf = (item) =>
    playback === 'stream' && fetchAudioUrl
      ? streamTrackOf(item, fetchAudioUrl)
      : previewTrackOf(item, { canPlay: playback === 'demo' });
  const saveOf = (artistId) =>
    savedArtists && artistId
      ? {
          saved: savedArtists.isSaved(artistId),
          pending: savedArtists.isPending(artistId),
          onToggle: () => savedArtists.toggle(artistId),
        }
      : null;

  // [더 보기] 뒤: 새로 나온 첫 곡으로 초점
  useEffect(() => {
    if (!showAll || !focusMore.current) return;
    focusMore.current = false;
    listRef.current?.querySelector(`li:nth-child(${FIRST_PAGE + 1}) button`)?.focus();
  }, [showAll]);

  // 목록에서 곡을 고르면 CD에 올리고 듣기를 시작한다. 좁은 화면에서는 턴테이블이 보이게 올린다
  function load(item) {
    const track = trackOf(item);
    setCurrentId(item.musicId);
    // 다른 곡이면 처음부터, 같은 곡이 멈춰 있으면(일시정지, 끝남, 실패) 이어서 다시 재생한다. 이미 듣는 중이면 그대로 둔다
    if (track && !(player.key === track.key && player.playing)) player.toggle(track);
    setAnnounce(`${item.rank}위 ${item.music?.title || '제목 없는 곡'}을 턴테이블에 올렸어요.`);
    const deck = deckRef.current;
    if (deck && deck.getBoundingClientRect().bottom < 80) {
      const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
      deck.scrollIntoView({ block: 'start', behavior: reduce ? 'auto' : 'smooth' });
    }
  }

  if (!current) return null;
  const track = trackOf(current);
  const active = Boolean(track) && player.key === track.key;
  const playing = active && player.playing;
  const title = current.music?.title || '제목 없는 곡';
  const name = current.artist?.name || '이름 없는 아티스트';
  const similarity = similarityText(current.matching?.musicSimilarity);
  const note = availabilityNote(active && player.revised.includes(track.key) ? 'MUSIC_REVISED' : current.availability);
  const reasons = orderedReasons(current.matching?.reasons);
  const conditions = conditionNames(current.eligibility?.passedConditions);
  const trust = trustSummary(current.trustProfile);
  const tags = cardTags(current);
  const badge = describeVerifications(current.trustProfile?.verifications ?? []);
  const genres = knownGenres(profiles[current.artistId]?.profile?.genres ?? []);
  const save = saveOf(current.artistId);
  const error = track && player.error?.key === track.key ? player.error.text : null;
  const duration = active ? player.duration : (track?.duration ?? 0);

  return (
    <div className="mt-results">
      <section
        ref={deckRef}
        className="mt-deck"
        aria-label="지금 고른 곡"
      >
        <div className="mt-deck-top">
          <GlassCd
            zones={zoneColors(selection)}
            spin={playing}
            playing={playing}
            level={player.level}
            progress={active ? (duration ? player.position / duration : 0) : null}
            className="mt-deck-cd"
          >
            <span className="mt-deck-label">
              <strong>{current.rank}위</strong>
              <small>{playing ? '듣는 중' : active ? '멈춤' : '올림'}</small>
            </span>
          </GlassCd>
          <div className="mt-deck-info">
            <p className="mt-deck-rank">{String(current.rank).padStart(2, '0')}</p>
            <h3 tabIndex={-1}>{title}</h3>
            <p className="mt-deck-artist">
              <span>{name}</span>
              <VerifiedBadge
                badgeItems={badge.badgeItems}
                listItems={badge.listItems}
                size={16}
              />
              {current.isNewArtist && <span className="mt-new">신규</span>}
            </p>
            {genres.length > 0 && (
              <ul
                className="mt-genres"
                aria-label="아티스트 장르"
              >
                {genres.map((code) => (
                  <li key={code}>
                    <span
                      style={{ background: GENRE_COLORS[code] }}
                      aria-hidden="true"
                    />
                    {genreShortName(code)}
                  </li>
                ))}
              </ul>
            )}
            {similarity !== null && (
              <p className="mt-deck-score">
                <strong>{similarity}</strong>
                <span>음악 유사도</span>
              </p>
            )}
            <div className="mt-deck-actions">
              {track && (
                <button
                  type="button"
                  className="mf-primary mt-play"
                  aria-pressed={playing}
                  aria-busy={(active && player.loading) || undefined}
                  onClick={() => player.toggle(track)}
                >
                  <Icon
                    name={playing ? 'pause' : 'play'}
                    size={18}
                  />
                  {playing ? '멈추기' : '듣기'}
                </button>
              )}
              {track && (
                <span className="mt-time">
                  {active && player.loading ? '곡을 불러오는 중' : playbackText(active ? player.position : 0, duration)}
                </span>
              )}
            </div>
            <div className="mt-deck-actions">
              {current.artistId && (
                <button
                  type="button"
                  className="mf-secondary"
                  aria-haspopup="dialog"
                  onClick={() => setArtistItem(current)}
                >
                  아티스트 정보
                </button>
              )}
              {save && (
                <button
                  type="button"
                  className="mf-secondary mt-save"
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
            </div>
          </div>
        </div>
        {error && (
          <p
            className="mt-alert"
            role="alert"
          >
            {error}
          </p>
        )}
        {note && (
          <p className="mt-note">
            <Icon
              name="info"
              size={16}
            />
            {note}
          </p>
        )}
        <div className="mt-why">
          {reasons.length > 0 && (
            <section>
              <h4>왜 추천했나요</h4>
              <dl>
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
              <ul className="mt-conditions">
                {conditions.map((text) => (
                  <li key={text}>{text}</li>
                ))}
              </ul>
            </section>
          )}
          <section>
            <h4>신뢰 정보</h4>
            <ul className="mt-trust">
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
            {tags.some((tag) => tag.tone === 'risk') && (
              <p className="mt-risk-note">주의할 기록이 있어요. 아티스트 정보에서 자세히 볼 수 있어요.</p>
            )}
          </section>
        </div>
      </section>

      <section
        className="mt-list"
        aria-labelledby="mt-list-title"
      >
        <p
          id="mt-list-title"
          className="mt-list-head"
        >
          <strong>추천 곡 {items.length}곡</strong>
          <span>음악 유사도 순</span>
        </p>
        <ol ref={listRef}>
          {shown.map((item) => {
            const on = item.musicId === current.musicId;
            const itemTrack = trackOf(item);
            const itemPlaying = on && Boolean(itemTrack) && player.key === itemTrack.key && player.playing;
            const itemGenres = knownGenres(profiles[item.artistId]?.profile?.genres ?? []);
            return (
              <li key={`${item.rank}-${item.musicId}`}>
                <button
                  type="button"
                  className={`mt-row${on ? ' is-on' : ''}`}
                  aria-pressed={on}
                  onClick={() => load(item)}
                >
                  <span className="mt-row-rank">
                    <span aria-hidden="true">{String(item.rank).padStart(2, '0')}</span>
                    <span className="mf-sr-only">{item.rank}위</span>
                  </span>
                  <span
                    className="mt-row-play"
                    aria-hidden="true"
                  >
                    <Icon
                      name={itemPlaying ? 'pause' : 'play'}
                      size={14}
                    />
                  </span>
                  <span className="mt-row-text">
                    <strong>{item.music?.title || '제목 없는 곡'}</strong>
                    <span>
                      {item.artist?.name || '이름 없는 아티스트'}
                      {itemGenres.length > 0 && (
                        <>
                          <i
                            style={{ background: GENRE_COLORS[itemGenres[0]] }}
                            aria-hidden="true"
                          />
                          {genreShortName(itemGenres[0])}
                        </>
                      )}
                    </span>
                  </span>
                  {similarityText(item.matching?.musicSimilarity) !== null && (
                    <span className="mt-row-score">
                      <span className="mf-sr-only">음악 유사도 </span>
                      {similarityText(item.matching?.musicSimilarity)}
                    </span>
                  )}
                </button>
              </li>
            );
          })}
        </ol>
        {rest > 0 && (
          <button
            type="button"
            className="mf-secondary mt-more"
            onClick={() => {
              focusMore.current = true;
              setShowAll(true);
            }}
          >
            {rest}곡 더 보기
          </button>
        )}
      </section>

      <p
        className="mf-sr-only"
        aria-live="polite"
      >
        {announce}
      </p>
      <ArtistModal
        item={artistItem}
        profile={artistItem ? profiles[artistItem.artistId] : null}
        save={artistItem ? saveOf(artistItem.artistId) : null}
        offer={offer}
        showTrustLink={showTrustLink}
        onRetry={() => artistItem && retry(artistItem.artistId)}
        onClose={() => setArtistItem(null)}
      />
    </div>
  );
}
