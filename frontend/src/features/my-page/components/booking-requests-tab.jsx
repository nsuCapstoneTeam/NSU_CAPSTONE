import { useEffect, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import { eventDetailPath, openInApp } from '../../../routes.js';
import { offersApi } from '../../offers/offers-api.js';
import { offerCard, offerErrorOf } from '../../offers/offers.js';
import { useOffers } from '../../offers/use-offers.js';
import '../../offers/components/offers.css';

const LISTS = [
  ['received', '받은 섭외 요청', 'EVENT_PARTNER'],
  ['mine', '내 지원', 'ARTIST'],
];
const EMPTY = {
  received: ['아직 도착한 섭외 요청이 없어요', '행사 관계자가 섭외 요청을 보내면 행사명, 일정, 출연료가 여기에 나와요.'],
  mine: ['아직 보낸 지원이 없어요', '행사 찾기에서 행사를 열고 [이 행사에 지원하기]로 지원할 수 있어요.'],
};

// 마이페이지 '섭외 요청' 메뉴 (아티스트, 계약 docs/api/22_offers.md §3.2·§4·§9, NSU-265)
// 받은 섭외 요청(거절)과 내 지원(취소)을 한 번에 읽어(initiator 없이) 둘로 나눠 보여 준다. 서버 순서(최근이 먼저) 그대로
// active: 이 탭이 지금 보이는지. 마이페이지는 모든 탭을 그려 두고 숨기므로, 탭을 열 때마다 새로 읽음
export default function BookingRequestsTab({ active = true, notify, api = offersApi }) {
  const offers = useOffers({ api });
  const { reload, apply } = offers;
  useEffect(() => {
    if (active) reload();
  }, [active, reload]);
  const [list, setList] = useState('received');
  // 진행 중인 요청 ID와, 한 번 더 확인하는 카드 ID
  // 요청은 한 번에 하나만: 진행 중이면 다른 카드의 [거절]·[지원 취소]·확인 버튼도 막아 진행 표시가 섞이지 않게 함
  const [busyId, setBusyId] = useState(null);
  const [confirmId, setConfirmId] = useState(null);
  const [failure, setFailure] = useState(null);

  const groups = Object.fromEntries(LISTS.map(([id, , initiator]) => [id, offers.items.filter((o) => o.initiator === initiator)]));
  const items = groups[list];

  async function close(card) {
    // 진행 중인 섭외 건만 (받은 요청은 거절, 내 지원은 취소). 그사이 끝난 카드에는 보내지 않음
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
      notify?.(card.action === 'reject' ? '섭외 요청을 거절했어요.' : '지원을 취소했어요.');
      setConfirmId(null);
      await reload();
    } catch (error) {
      const result = offerErrorOf(error);
      setFailure({ id: card.id, message: result.message });
      setConfirmId(null);
      if (result.action === 'reload') await reload();
    } finally {
      setBusyId(null);
    }
  }

  let body;
  if (offers.status === 'idle' || (offers.status === 'loading' && !offers.items.length)) {
    body = <p role="status" className="offer-loading">섭외 요청을 불러오는 중이에요.</p>;
  } else if (offers.status === 'error' && !offers.items.length) {
    body = (
      <div className="offer-alert" role="alert">
        <p>{offers.error}</p>
        <button type="button" className="secondary" onClick={reload}>
          다시 불러오기
        </button>
      </div>
    );
  } else if (!items.length) {
    const [title, text] = EMPTY[list];
    body = (
      <div className="booking-empty">
        <Icon name="inbox" size={28} />
        <strong>{title}</strong>
        <span>{text}</span>
      </div>
    );
  } else {
    body = (
      <ul className="offer-list">
        {items.map((offer) => {
          const card = offerCard(offer);
          const busy = busyId === card.id;
          // 다른 카드의 요청이 진행 중이면 이 카드의 버튼도 막음
          const locked = busyId !== null;
          const path = eventDetailPath(offer.eventId);
          return (
            <li key={card.id} className="offer-card">
              <p className="offer-card-top">
                <span className={`offer-badge is-${card.status.tone}`}>{card.status.label}</span>
                <small>{card.when}</small>
              </p>
              <h3>{card.title}</h3>
              {card.lines && (
                <p className="offer-card-meta">
                  <span>{card.lines.when}</span>
                  <span>{card.lines.place}</span>
                </p>
              )}
              {card.lines?.hidden && <p className="offer-hidden">비공개 행사라 끝난 요청의 장소와 조건은 볼 수 없는 정보예요.</p>}
              <p className="offer-card-fee">
                <span>{card.feeLabel}</span>
                <strong>{card.fee}</strong>
              </p>
              {card.message && <p className="offer-message offer-card-message">{card.message}</p>}
              {card.changed && <p className="offer-changed">보낸 뒤 행사 내용이 바뀌었어요. 행사를 다시 확인해 주세요.</p>}
              {failure?.id === card.id && (
                <p className="offer-error" role="alert">
                  {failure.message}
                </p>
              )}
              {confirmId === card.id && card.action ? (
                <div className="offer-confirm" role="group" aria-label={card.action === 'reject' ? '섭외 요청 거절 확인' : '지원 취소 확인'}>
                  <p>{card.action === 'reject' ? '이 섭외 요청을 거절할까요? 거절하면 되돌릴 수 없어요.' : '지원을 취소할까요? 다시 지원하면 새 지원으로 보내져요.'}</p>
                  <div className="offer-buttons is-end">
                    <button type="button" className="secondary" disabled={locked} onClick={() => setConfirmId(null)}>
                      그대로 두기
                    </button>
                    <button type="button" className="primary offer-danger-fill" disabled={locked} onClick={() => close(card)}>
                      {busy ? '보내는 중' : card.action === 'reject' ? '거절하기' : '취소하기'}
                    </button>
                  </div>
                </div>
              ) : (
                (card.canOpenEvent || card.action) && (
                  <div className="offer-buttons is-end">
                    {card.canOpenEvent && (
                      <a className="secondary" href={path} onClick={(e) => openInApp(e, path)}>
                        행사 보기
                      </a>
                    )}
                    {card.action && (
                      <button
                        type="button"
                        className="secondary offer-danger"
                        aria-label={`${card.title} ${card.action === 'reject' ? '섭외 요청 거절' : '지원 취소'}`}
                        disabled={locked}
                        onClick={() => setConfirmId(card.id)}
                      >
                        {card.action === 'reject' ? '거절' : '지원 취소'}
                      </button>
                    )}
                  </div>
                )
              )}
            </li>
          );
        })}
      </ul>
    );
  }

  return (
    <section className="panel booking-requests" aria-label="섭외 요청 목록">
      <div className="offer-switch" role="group" aria-label="목록 고르기">
        {LISTS.map(([id, label]) => (
          <button key={id} type="button" aria-pressed={list === id} onClick={() => setList(id)}>
            {label}
            <span>{groups[id].length}</span>
          </button>
        ))}
      </div>
      {offers.status === 'error' && offers.items.length > 0 && (
        <div className="offer-alert" role="alert">
          <p>{offers.error}</p>
          <button type="button" className="secondary" onClick={reload}>
            다시 불러오기
          </button>
        </div>
      )}
      {body}
      {api.mode !== 'server' && <small className="offer-demo-note">체험 모드의 예시예요. 새로고침하면 처음 예시로 돌아가요.</small>}
    </section>
  );
}
