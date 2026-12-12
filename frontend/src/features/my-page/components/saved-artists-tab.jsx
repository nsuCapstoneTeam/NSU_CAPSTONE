import { useEffect, useEffectEvent, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import { savedArtistCard } from '../saved-artists.js';
import VerifiedBadge from './verified-badge.jsx';

// 마이페이지 '관심 아티스트' 메뉴 (행사 관계자): 매칭 결과에서 저장한 아티스트 카드 목록
// savedArtists: use-saved-artists.js의 값. 서버 모드는 이 메뉴를 열 때 목록을 새로 읽음 (계약 18 §9)
export default function SavedArtistsTab({ savedArtists }) {
  const load = useEffectEvent(() => savedArtists.refresh());
  useEffect(() => {
    load();
  }, []);
  const { status, items } = savedArtists;

  if (status === 'error' && !items.length) {
    return (
      <section className="panel saved-empty">
        <strong>관심 아티스트를 불러오지 못했어요</strong>
        <span>잠시 뒤 다시 불러와 주세요.</span>
        <button
          type="button"
          className="secondary"
          onClick={savedArtists.refresh}
        >
          다시 불러오기
        </button>
      </section>
    );
  }
  if (status !== 'ready' && !items.length) {
    return (
      <p
        className="panel saved-empty"
        role="status"
      >
        관심 아티스트를 불러오는 중이에요.
      </p>
    );
  }
  if (!items.length)
    return (
      <section className="panel saved-empty">
        <Icon
          name="bookmark"
          size={28}
        />
        <strong>아직 저장한 아티스트가 없어요</strong>
        <span>아티스트 매칭 결과에서 북마크를 누르면 여기에 모아 볼 수 있어요.</span>
      </section>
    );
  const cards = items.map(savedArtistCard);
  return (
    <ul
      className="saved-grid"
      aria-label={`관심 아티스트 ${cards.length}명`}
    >
      {cards.map((a) => (
        <SavedCard
          key={a.id}
          card={a}
          pending={savedArtists.isPending(a.id)}
          onRemove={() => savedArtists.toggle(a.id)}
        />
      ))}
    </ul>
  );
}

function SavedCard({ card, pending, onRemove }) {
  const [imageFailed, setImageFailed] = useState(false);
  const image = card.image && !imageFailed ? card.image : null;
  return (
    <li className="saved-card">
      <div className="saved-card-head">
        <span
          className={`saved-initial tone-${card.tone}`}
          aria-hidden="true"
        >
          {image ? (
            <img
              src={image}
              alt=""
              onError={() => setImageFailed(true)}
            />
          ) : (
            card.name.charAt(0)
          )}
        </span>
        <div>
          <p className="saved-name">
            <strong>{card.name}</strong>
            <VerifiedBadge
              badgeItems={card.badge.badgeItems}
              listItems={card.badge.listItems}
            />
          </p>
          <p className="saved-genres">{card.sub}</p>
        </div>
      </div>
      <dl className="saved-meta">
        {card.meta.map(([label, value]) => (
          <div key={label}>
            <dt>{label}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      <button
        type="button"
        className="secondary"
        onClick={onRemove}
        disabled={pending}
        aria-label={`${card.name} 관심 아티스트에서 저장 해제`}
      >
        {pending ? '해제하는 중…' : '저장 해제'}
      </button>
    </li>
  );
}
