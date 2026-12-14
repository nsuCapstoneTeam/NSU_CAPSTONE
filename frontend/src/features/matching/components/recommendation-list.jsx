import { useEffect, useRef, useState } from 'react';
import ArtistModal from './artist-modal.jsx';
import RecommendationCard from './recommendation-card.jsx';
import { FIRST_PAGE } from '../recommendation-card.js';
import { previewTrackOf, streamTrackOf, waveBars } from '../song-preview.js';
import { useArtistProfiles } from '../use-artist-profiles.js';
import useTrackPlayer from '../use-track-player.js';

const VIZ_BARS = 40; // 카드 몸통에 깔리는 음파 막대 수

// 추천 곡 목록 (NSU-126·90): 상위 10곡 → 더보기(서버를 다시 부르지 않음, 계약 02 §2.1)
// 넓은 화면(1100px 이상)에서는 결과 칸이 화면 높이에 맞춰 붙고, 목록은 칸 안(.rec-scroll)에서 내려간다 (NSU-266)
// items: recommendations[] (rank 오름차순)
// playback: 곡 듣기 방식. 'demo'(예시 박자 소리) · 'stream'(서버에서 원본 주소를 받아 재생, NSU-267) · null(재생 버튼 없음)
// fetchAudioUrl(musicId, playbackToken): 'stream'일 때 재생 주소를 받는 함수 (instant-playback.js)
// savedArtists: 관심 아티스트 (NSU-260). 없으면 카드에 [저장]을 그리지 않음
// showTrustLink: 정보 모달에 확인 항목 화면 링크를 보일지 (서버 모드만)
// offer: 정보 모달의 [섭외 요청 보내기] { myEvents, notify, onAddEvent } (NSU-265). 없으면 그리지 않음
export default function RecommendationList({
  items,
  playback = null,
  fetchAudioUrl = null,
  savedArtists = null,
  offer = null,
  showTrustLink = false,
}) {
  const [showAll, setShowAll] = useState(false);
  // 목록 칸이 넘쳐 안에서 내려가는지. 넘칠 때만 칸에 Tab으로 들어가 키보드로 내릴 수 있게 한다
  const scrollRef = useRef(null);
  const [scrollable, setScrollable] = useState(false);
  // [더 보기]를 눌렀음: 새로 나온 첫 곡으로 포커스를 옮김 (버튼이 사라져 포커스가 길을 잃지 않게)
  const focusMore = useRef(false);
  // 펼친 곡 (처음에는 1위를 펼쳐 둠, 한 번에 하나)
  const [openId, setOpenId] = useState(items[0]?.musicId ?? null);
  const player = useTrackPlayer();
  const shown = showAll ? items : items.slice(0, FIRST_PAGE);
  const rest = items.length - shown.length;
  const { profiles, retry } = useArtistProfiles(shown.map((item) => item.artistId));
  // 정보 모달로 연 추천 항목 (null이면 닫힘)
  const [artistItem, setArtistItem] = useState(null);
  const saveOf = (artistId) =>
    savedArtists && artistId
      ? {
          saved: savedArtists.isSaved(artistId),
          pending: savedArtists.isPending(artistId),
          onToggle: () => savedArtists.toggle(artistId),
        }
      : null;

  // 칸이 넘치는지: 칸이나 목록의 크기가 바뀔 때마다 다시 잰다 (더 보기, 카드 펼침, 화면 크기)
  useEffect(() => {
    const box = scrollRef.current;
    if (!box || typeof ResizeObserver === 'undefined') return undefined;
    const measure = () => setScrollable(box.scrollHeight > box.clientHeight + 1);
    const observer = new ResizeObserver(measure);
    observer.observe(box);
    if (box.firstElementChild) observer.observe(box.firstElementChild);
    return () => observer.disconnect();
  }, []);

  // [더 보기] 뒤: 새로 나온 첫 곡의 제목으로 포커스하고 칸 안에서 보이게 (움직임 줄이기 설정이면 바로)
  useEffect(() => {
    if (!showAll || !focusMore.current) return;
    focusMore.current = false;
    const card = scrollRef.current?.querySelector(`.rec-list > li:nth-child(${FIRST_PAGE + 1})`);
    const title = card?.querySelector('h3');
    if (!title) return;
    const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    title.focus({ preventScroll: true });
    // 카드 전체가 보이게 (제목만 맞추면 카드 아래쪽이 칸 밖에 남음)
    card.scrollIntoView?.({ block: 'nearest', behavior: reduce ? 'auto' : 'smooth' });
  }, [showAll]);

  return (
    <>
      <div
        ref={scrollRef}
        className="rec-scroll"
        role="region"
        aria-label="추천 곡 목록"
        tabIndex={scrollable ? 0 : undefined}
      >
        <ol className="rec-list">
          {shown.map((item) => {
            const track =
              playback === 'stream' && fetchAudioUrl ? streamTrackOf(item, fetchAudioUrl) : previewTrackOf(item, { canPlay: playback === 'demo' });
            const active = Boolean(track) && player.key === track.key;
            return (
              <RecommendationCard
                key={`${item.rank}-${item.musicId}`}
                item={item}
                expanded={openId === item.musicId}
                onToggle={() => setOpenId((prev) => (prev === item.musicId ? null : item.musicId))}
                genres={profiles[item.artistId]?.profile?.genres ?? []}
                save={saveOf(item.artistId)}
                onOpenArtist={item.artistId ? () => setArtistItem(item) : null}
                player={
                  track && {
                    active,
                    playing: active && player.playing,
                    position: active ? player.position : 0,
                    // 듣는 곡은 파일에서 읽은 길이(재생기), 나머지는 곡 정보의 길이
                    duration: active ? player.duration : track.duration,
                    viz: active ? waveBars(track, VIZ_BARS) : [],
                    level: player.level,
                    loading: active && player.loading,
                    error: player.error?.key === track.key ? player.error.text : null,
                    revised: player.revised.includes(track.key),
                    onToggle: () => player.toggle(track),
                  }
                }
              />
            );
          })}
        </ol>
        {rest > 0 && (
          <button
            type="button"
            className="secondary rec-more"
            onClick={() => {
              focusMore.current = true;
              setShowAll(true);
            }}
          >
            {rest}곡 더 보기
          </button>
        )}
      </div>
      <ArtistModal
        item={artistItem}
        profile={artistItem ? profiles[artistItem.artistId] : null}
        save={artistItem ? saveOf(artistItem.artistId) : null}
        offer={offer}
        showTrustLink={showTrustLink}
        onRetry={() => artistItem && retry(artistItem.artistId)}
        onClose={() => setArtistItem(null)}
      />
    </>
  );
}
