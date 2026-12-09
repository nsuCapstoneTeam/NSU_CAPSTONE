import { useState } from 'react';
import RecommendationCard from './recommendation-card.jsx';
import { FIRST_PAGE } from '../recommendation-card.js';

// 추천 곡 목록 (NSU-126·90): 상위 10곡 → 더보기(서버를 다시 부르지 않음, 계약 02 §2.1)
// items: recommendations[] (rank 오름차순)
export default function RecommendationList({ items }) {
  const [showAll, setShowAll] = useState(false);
  // 펼친 곡 (처음에는 1위를 펼쳐 둠, 한 번에 하나)
  const [openId, setOpenId] = useState(items[0]?.musicId ?? null);
  const shown = showAll ? items : items.slice(0, FIRST_PAGE);
  const rest = items.length - shown.length;

  return (
    <>
      <ol className="rec-list">
        {shown.map((item) => (
          <RecommendationCard
            key={`${item.rank}-${item.musicId}`}
            item={item}
            expanded={openId === item.musicId}
            onToggle={() => setOpenId((prev) => (prev === item.musicId ? null : item.musicId))}
          />
        ))}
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
