import { useState } from 'react';
import RecommendationCard from './recommendation-card.jsx';
import { FIRST_PAGE } from '../recommendation-card.js';
import { previewTrackOf, waveBars } from '../song-preview.js';
import { useArtistProfiles } from '../use-artist-profiles.js';
import useTrackPlayer from '../use-track-player.js';

const VIZ_BARS = 40; // 카드 몸통에 깔리는 음파 막대 수

// 추천 곡 목록 (NSU-126·90): 상위 10곡 → 더보기(서버를 다시 부르지 않음, 계약 02 §2.1)
// items: recommendations[] (rank 오름차순), canPlay: 곡 듣기를 쓸 수 있는지 (지금은 체험 모드만, song-preview.js)
// savedArtists: 관심 아티스트 (NSU-260). 없으면 카드에 [저장]을 그리지 않음
export default function RecommendationList({ items, canPlay = false, savedArtists = null }) {
  const [showAll, setShowAll] = useState(false);
  // 펼친 곡 (처음에는 1위를 펼쳐 둠, 한 번에 하나)
  const [openId, setOpenId] = useState(items[0]?.musicId ?? null);
  const player = useTrackPlayer();
  const shown = showAll ? items : items.slice(0, FIRST_PAGE);
  const rest = items.length - shown.length;
  const profiles = useArtistProfiles(shown.map((item) => item.artistId));

  return (
    <>
      <ol className="rec-list">
        {shown.map((item) => {
          const track = previewTrackOf(item, { canPlay });
          const active = Boolean(track) && player.key === track.key;
          return (
            <RecommendationCard
              key={`${item.rank}-${item.musicId}`}
              item={item}
              expanded={openId === item.musicId}
              onToggle={() => setOpenId((prev) => (prev === item.musicId ? null : item.musicId))}
              genres={profiles[item.artistId]?.profile?.genres ?? []}
              save={
                savedArtists && item.artistId
                  ? {
                      saved: savedArtists.isSaved(item.artistId),
                      pending: savedArtists.isPending(item.artistId),
                      onToggle: () => savedArtists.toggle(item.artistId),
                    }
                  : null
              }
              player={
                track && {
                  active,
                  playing: active && player.playing,
                  position: active ? player.position : 0,
                  duration: track.duration,
                  viz: active ? waveBars(track, VIZ_BARS) : [],
                  level: player.level,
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
          onClick={() => setShowAll(true)}
        >
          {rest}곡 더 보기
        </button>
      )}
    </>
  );
}
