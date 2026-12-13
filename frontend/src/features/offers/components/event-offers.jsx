import { useEffect, useRef, useState } from 'react';
import ArtistModal from '../../matching/components/artist-modal.jsx';
import { useArtistProfiles } from '../../matching/use-artist-profiles.js';
import VerifiedBadge from '../../my-page/components/verified-badge.jsx';
import { offersApi } from '../offers-api.js';
import { offerErrorOf, organizerCard } from '../offers.js';
import { useOffers } from '../use-offers.js';
import './offers.css';

const LISTS = [
  ['received', '받은 지원', 'ARTIST'],
  ['sent', '보낸 섭외 요청', 'EVENT_PARTNER'],
];
const EMPTY = {
  received: '아직 이 행사에 지원한 아티스트가 없어요.',
  sent: '아직 이 행사로 보낸 섭외 요청이 없어요. 아티스트 매칭이나 관심 아티스트의 정보 창에서 보낼 수 있어요.',
};

// 마이페이지 내 행사 카드 안의 '지원과 섭외 요청' (행사 관계자, 계약 docs/api/22_offers.md §3.1·§4·§9, NSU-265 PR 2)
// 펼칠 때 그 행사의 섭외 건을 한 번에 읽어(initiator 없이) [받은 지원]·[보낸 섭외 요청]으로 나눠 보여 준다. 서버 순서 그대로
// 받은 지원은 [거절], 보낸 요청은 [요청 취소] (한 번 더 확인, 한 번에 한 건). [아티스트 정보]로 정보 창을 연다
//   event: 내 행사, onCount(n): 읽은 섭외 건 수를 카드 버튼에 알림
//   active: 내 행사 탭이 보이는지. 다시 보이면 새로 읽음 (관심 아티스트 탭 등에서 보낸 요청이 보이게)
export default function EventOffers({ event, notify, onCount, active = true, api = offersApi }) {
  const offers = useOffers({ api, eventId: event.id, forEvent: true });
  const { reload, apply } = offers;
  useEffect(() => {
    if (active) reload();
  }, [active, reload]);
  useEffect(() => {
    if (offers.status === 'ready') onCount?.(offers.items.length);
  }, [offers.status, offers.items.length, onCount]);

  const [list, setList] = useState('received');
  const [busyId, setBusyId] = useState(null);
  const [confirmId, setConfirmId] = useState(null);
  const [failure, setFailure] = useState(null);
  const rootRef = useRef(null);
  // 확인 칸을 열고 닫을 때와 처리 뒤 키보드 포커스를 옮길 곳 (data-focus 값)
  const focusNext = useRef(null);
  useEffect(() => {
    const target = focusNext.current;
    if (!target) return;
    focusNext.current = null;
    rootRef.current?.querySelector(`[data-focus="${target}"]`)?.focus();
  });
  const openConfirm = (id) => {
    focusNext.current = `keep-${id}`;
    setConfirmId(id);
  };
  const closeConfirm = (id) => {
    focusNext.current = `action-${id}`;
    setConfirmId(null);
  };
  // 정보 창으로 연 섭외 건 (아티스트 카드와 Trust Profile이 들어 있음)
  const [openItem, setOpenItem] = useState(null);
  const { profiles, retry } = useArtistProfiles(openItem ? [openItem.artistId] : []);

  const groups = Object.fromEntries(LISTS.map(([id, , initiator]) => [id, offers.items.filter((o) => o.initiator === initiator)]));
  const items = groups[list];

  async function close(card) {
    if (busyId !== null || (card.action !== 'reject' && card.action !== 'cancel')) {
      setConfirmId(null);
      return;
    }
    setBusyId(card.id);
    setFailure(null);
    try {
      if (card.action === 'reject') await api.reject(card.id);
      else await api.cancel(card.id);
      apply({ type: 'closed', offerId: card.id, status: card.action === 'reject' ? 'REJECTED' : 'CANCELLED', at: new Date().toISOString() });
      notify?.(card.action === 'reject' ? '지원을 거절했어요.' : '섭외 요청을 취소했어요.');
      // 처리가 끝나면 그 카드로 포커스 (버튼이 사라지므로)
      focusNext.current = `card-${card.id}`;
      setConfirmId(null);
      await reload();
    } catch (error) {
      const result = offerErrorOf(error, 'organizer', 'close');
      setFailure({ id: card.id, message: result.message });
      focusNext.current = `card-${card.id}`;
      setConfirmId(null);
      if (result.action === 'reload') await reload();
    } finally {
      setBusyId(null);
    }
  }

  let body;
  if (offers.status === 'idle' || (offers.status === 'loading' && !offers.items.length)) {
    body = (
      <p
        className="offer-loading"
        role="status"
      >
        지원과 섭외 요청을 불러오는 중이에요.
      </p>
    );
  } else if (offers.status === 'error' && !offers.items.length) {
    body = (
      <div
        className="offer-alert"
        role="alert"
      >
        <p>{offers.error}</p>
        <button
          type="button"
          className="secondary"
          onClick={reload}
        >
          다시 불러오기
        </button>
      </div>
    );
  } else if (!items.length) {
    body = <p className="eo-empty">{EMPTY[list]}</p>;
  } else {
    body = (
      <ul className="eo-list">
        {items.map((offer) => {
          const card = organizerCard(offer);
          const locked = busyId !== null;
          const busy = busyId === card.id;
          const label = card.action === 'reject' ? '지원 거절' : '섭외 요청 취소';
          return (
            <li
              key={card.id}
              className="eo-card"
              tabIndex={-1}
              data-focus={`card-${card.id}`}
              aria-label={`${card.artist.name} ${card.status.label}`}
            >
              <div className="eo-head">
                <span
                  className="eo-avatar"
                  aria-hidden="true"
                >
                  {card.artist.image ? (
                    <img
                      src={card.artist.image}
                      alt=""
                    />
                  ) : (
                    card.artist.name.slice(0, 1)
                  )}
                </span>
                <span className="eo-who">
                  <strong>
                    {card.artist.name}
                    <VerifiedBadge
                      badgeItems={card.artist.badge.badgeItems}
                      listItems={card.artist.badge.listItems}
                      size={16}
                    />
                  </strong>
                  <small>{card.artist.sub}</small>
                </span>
                <span className="eo-status">
                  <span className={`offer-badge is-${card.status.tone}`}>{card.status.label}</span>
                  <small>{card.when}</small>
                </span>
              </div>
              <p className="offer-card-fee">
                <span>{card.feeLabel}</span>
                <strong>{card.fee}</strong>
              </p>
              {card.message && <p className="offer-message offer-card-message">{card.message}</p>}
              {failure?.id === card.id && (
                <p
                  className="offer-error"
                  role="alert"
                >
                  {failure.message}
                </p>
              )}
              {confirmId === card.id && card.action ? (
                <div
                  className="offer-confirm"
                  role="group"
                  aria-label={`${card.artist.name} ${label} 확인`}
                >
                  <p>
                    {card.action === 'reject'
                      ? '이 지원을 거절할까요? 거절하면 이 아티스트는 이 행사에 다시 지원할 수 없어요.'
                      : '섭외 요청을 취소할까요? 다시 보내면 새 요청으로 보내져요.'}
                  </p>
                  <div className="offer-buttons is-end">
                    <button
                      type="button"
                      className="secondary"
                      disabled={locked}
                      data-focus={`keep-${card.id}`}
                      onClick={() => closeConfirm(card.id)}
                    >
                      그대로 두기
                    </button>
                    <button
                      type="button"
                      className="primary offer-danger-fill"
                      disabled={locked}
                      onClick={() => close(card)}
                    >
                      {busy ? '보내는 중' : card.action === 'reject' ? '거절하기' : '취소하기'}
                    </button>
                  </div>
                </div>
              ) : (
                <div className="offer-buttons is-end">
                  <button
                    type="button"
                    className="secondary"
                    aria-haspopup="dialog"
                    aria-label={`${card.artist.name} 아티스트 정보`}
                    onClick={() => setOpenItem(offer)}
                  >
                    아티스트 정보
                  </button>
                  {card.action && (
                    <button
                      type="button"
                      className="secondary offer-danger"
                      aria-label={`${card.artist.name} ${label}`}
                      disabled={locked}
                      data-focus={`action-${card.id}`}
                      onClick={() => openConfirm(card.id)}
                    >
                      {card.action === 'reject' ? '거절' : '요청 취소'}
                    </button>
                  )}
                </div>
              )}
            </li>
          );
        })}
      </ul>
    );
  }

  return (
    <section
      className="eo"
      ref={rootRef}
      aria-label={`${event.name} 지원과 섭외 요청`}
    >
      <div
        className="offer-switch"
        role="group"
        aria-label="목록 고르기"
      >
        {LISTS.map(([id, label]) => (
          <button
            key={id}
            type="button"
            aria-pressed={list === id}
            onClick={() => setList(id)}
          >
            {label}
            <span>{groups[id].length}</span>
          </button>
        ))}
      </div>
      {offers.status === 'error' && offers.items.length > 0 && (
        <div
          className="offer-alert"
          role="alert"
        >
          <p>{offers.error} 아래는 마지막으로 불러온 목록이에요.</p>
          <button
            type="button"
            className="secondary"
            onClick={reload}
          >
            다시 불러오기
          </button>
        </div>
      )}
      {body}
      <ArtistModal
        item={openItem}
        profile={openItem ? profiles[openItem.artistId] : null}
        showTrustLink={api.mode === 'server'}
        onRetry={() => openItem && retry(openItem.artistId)}
        onClose={() => setOpenItem(null)}
      />
    </section>
  );
}
