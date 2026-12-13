import { useEffect, useEffectEvent, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import ArtistModal from '../../matching/components/artist-modal.jsx';
import { useArtistProfiles } from '../../matching/use-artist-profiles.js';
import { savedArtistCard } from '../saved-artists.js';
import VerifiedBadge from './verified-badge.jsx';

// 마이페이지 '관심 아티스트' 메뉴 (행사 관계자): 매칭 결과에서 저장한 아티스트 카드 목록
// savedArtists: use-saved-artists.js의 값
// active: 이 탭이 지금 보이는지. 마이페이지는 모든 탭을 그려 두고 숨기므로, 탭을 열 때마다 서버 목록을 새로 읽음 (계약 18 §9)
// 카드의 이름·사진을 누르면 매칭 결과와 같은 아티스트 정보 모달을 엶 (NSU-260)
// offer: 정보 모달의 [섭외 요청 보내기] { myEvents, notify, onAddEvent } (NSU-265)
export default function SavedArtistsTab({ savedArtists, active = true, offer = null }) {
  const load = useEffectEvent(() => savedArtists.refresh());
  useEffect(() => {
    if (active) load();
  }, [active]);
  const { status, items } = savedArtists;
  // 모달로 연 저장 항목. 소개(bio)는 목록에 없어 연 아티스트의 프로필만 따로 읽음 (계약 09 §4.2)
  const [openItem, setOpenItem] = useState(null);
  const { profiles, retry } = useArtistProfiles(openItem ? [openItem.artistId] : []);
  const modal = (
    <ArtistModal
      item={openItem}
      offer={offer}
      profile={openItem ? profiles[openItem.artistId] : null}
      save={
        openItem
          ? {
              saved: savedArtists.isSaved(openItem.artistId),
              pending: savedArtists.isPending(openItem.artistId),
              onToggle: () => savedArtists.toggle(openItem.artistId),
            }
          : null
      }
      showTrustLink={savedArtists.isServer}
      onRetry={() => openItem && retry(openItem.artistId)}
      onClose={() => setOpenItem(null)}
    />
  );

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
      <>
      {modal}
      <section className="panel saved-empty">
        <Icon
          name="bookmark"
          size={28}
        />
        <strong>아직 저장한 아티스트가 없어요</strong>
        <span>아티스트 매칭 결과에서 북마크를 누르면 여기에 모아 볼 수 있어요.</span>
      </section>
      </>
    );
  const cards = items.map((item) => ({ item, card: savedArtistCard(item) }));
  return (
    <>
    {modal}
    {/* 앞서 받은 카드는 두고, 새로 읽기에 실패했다는 것과 [다시 불러오기]를 함께 보임 */}
    {status === 'error' && (
      <div
        className="saved-error"
        role="alert"
      >
        <span>관심 아티스트를 새로 불러오지 못했어요. 아래는 앞서 불러온 목록이에요.</span>
        <button
          type="button"
          className="secondary"
          onClick={savedArtists.refresh}
        >
          다시 불러오기
        </button>
      </div>
    )}
    <ul
      className="saved-grid"
      aria-label={`관심 아티스트 ${cards.length}명`}
    >
      {cards.map(({ item, card }) => (
        <SavedCard
          key={card.id}
          card={card}
          pending={savedArtists.isPending(card.id)}
          onRemove={() => savedArtists.toggle(card.id)}
          onOpen={() => setOpenItem(item)}
        />
      ))}
    </ul>
    </>
  );
}

function SavedCard({ card, pending, onRemove, onOpen }) {
  const [imageFailed, setImageFailed] = useState(false);
  const image = card.image && !imageFailed ? card.image : null;
  return (
    <li className="saved-card">
      <div className="saved-card-head">
        {/* 사진은 마우스로 누를 수 있게만 두고, 키보드는 이름 버튼 하나로 엶 (같은 일을 하는 칸을 두 번 지나지 않게) */}
        <button
          type="button"
          className={`saved-initial saved-open tone-${card.tone}`}
          tabIndex={-1}
          aria-hidden="true"
          onClick={onOpen}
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
        </button>
        <div>
          <p className="saved-name">
            <button
              type="button"
              className="saved-open saved-name-open"
              aria-haspopup="dialog"
              onClick={onOpen}
            >
              {card.name}
            </button>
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
