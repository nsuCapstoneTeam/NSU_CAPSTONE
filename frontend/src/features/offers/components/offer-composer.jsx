import { useEffect, useId, useRef, useState } from 'react';
import { feeText } from '../../my-page/saved-artists.js';
import { offersApi } from '../offers-api.js';
import {
  MESSAGE_MAX,
  eventOptionText,
  feeInputText,
  messageLength,
  offerErrorOf,
  parseFee,
  sendableEvents,
  wonText,
} from '../offers.js';
import './offers.css';

// 아티스트 정보 창 안의 섭외 요청 작성 (계약 docs/api/22_offers.md §2.2·§9, NSU-265 PR 2, Figma 시안 A~D)
// 내 행사(시작 전, 취소하지 않은 행사)를 고르고 출연료와 메시지를 적어 보낸다. 보낸 뒤에는 보낸 내용과 [요청 취소]
// 보내기는 다시 보내지 않는다. 응답을 못 받으면 보냈는지 먼저 확인하라고 안내한다 (§6)
//   artist: { artistId, name, feeMin, feeMax } 받을 아티스트, card: 체험 모드에서 내 행사 목록에 보일 { artist, trustProfile }
//   myEvents: 내 행사 (use-my-events.js: events, status, reload, mode)
//   onBack: 아티스트 정보로, onClose: 창 닫기, onAddEvent: 행사 등록 화면으로
export default function OfferComposer({ artist, card, myEvents, notify, onBack, onClose, onAddEvent, api = offersApi }) {
  const ids = useId();
  const events = sendableEvents(myEvents?.events ?? [], { checkStart: myEvents?.mode === 'server' });
  // 고른 행사 id. 목록을 처음 받으면 맨 앞 행사로 고정해, 기본으로 보인 행사도 사용자가 고른 행사처럼 다룬다
  const [eventId, setEventId] = useState(null);
  if (eventId === null && events.length > 0) setEventId(events[0].id);
  const [fee, setFee] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState(null);
  // 보낸 섭외 건과 그 행사 (보낸 뒤 화면)
  const [sent, setSent] = useState(null);
  const listRef = useRef(null);
  // 고른 행사(기본 행사 포함)가 목록에서 빠지면(그사이 시작·취소) 다른 행사로 바꾸지 않고 다시 고르게 함
  const chosen = eventId === null ? null : (events.find((e) => e.id === eventId) ?? null);
  const lost = eventId !== null && !chosen;

  // 고른 행사가 목록 안에서 보이게 (화살표 키로 고를 때). 움직임 줄이기 설정이면 바로 그 자리로
  useEffect(() => {
    const node = listRef.current?.querySelector('[data-chosen="true"]');
    if (!node?.scrollIntoView) return;
    const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    node.scrollIntoView({ block: 'nearest', behavior: reduce ? 'auto' : 'smooth' });
  }, [chosen?.id]);

  const head = (
    <h3
      className="oc-title"
      id={`${ids}-title`}
      tabIndex={-1}
    >
      섭외 요청 보내기
    </h3>
  );

  if (myEvents?.status === 'loading' || myEvents?.status === 'idle') {
    return (
      <div className="oc">
        {head}
        <p
          className="offer-loading"
          role="status"
        >
          내 행사를 불러오는 중이에요.
        </p>
      </div>
    );
  }
  if (myEvents?.status === 'error' && !events.length) {
    return (
      <div className="oc">
        {head}
        <div
          className="offer-alert"
          role="alert"
        >
          <p>내 행사를 불러오지 못했어요. 다시 불러와 주세요.</p>
          <button
            type="button"
            className="secondary"
            onClick={myEvents.reload}
          >
            다시 불러오기
          </button>
        </div>
      </div>
    );
  }

  if (sent) {
    return (
      <div className="oc">
        <p
          className="oc-done"
          role="status"
          tabIndex={-1}
        >
          {artist.name} 님에게 섭외 요청을 보냈어요.
        </p>
        <dl className="offer-summary">
          <div>
            <dt>행사</dt>
            <dd>{sent.event.name}</dd>
          </div>
          <div>
            <dt>출연료</dt>
            <dd className="offer-fee">{wonText(sent.offer.fee)}</dd>
          </div>
          {sent.offer.message && (
            <div>
              <dt>메시지</dt>
              <dd className="offer-message">{sent.offer.message}</dd>
            </div>
          )}
        </dl>
        {failure && (
          <div
            className="offer-alert"
            role="alert"
          >
            <p>{failure.message}</p>
          </div>
        )}
        <div className="offer-buttons is-end">
          {!sent.closed && (
            <button
              type="button"
              className="secondary offer-danger"
              disabled={busy}
              onClick={async () => {
                setBusy(true);
                setFailure(null);
                try {
                  await api.cancel(sent.offer.id);
                  notify?.('섭외 요청을 취소했어요.');
                  setSent(null);
                } catch (error) {
                  const result = offerErrorOf(error, 'organizer', 'cancelSent');
                  setFailure(result);
                  // 이미 끝난 요청(아티스트가 먼저 거절 등)이면 [요청 취소]를 거둠
                  if (result.action === 'closed') setSent((prev) => (prev ? { ...prev, closed: true } : prev));
                } finally {
                  setBusy(false);
                }
              }}
            >
              {busy ? '보내는 중' : '요청 취소'}
            </button>
          )}
          <button
            type="button"
            className="secondary"
            onClick={onBack}
          >
            아티스트 정보로
          </button>
          <button
            type="button"
            className="primary"
            onClick={onClose}
          >
            닫기
          </button>
        </div>
        <small className="oc-note">아티스트가 거절하면 마이페이지 내 행사에서 볼 수 있어요. 수락과 대화는 아직 준비 중이에요.</small>
      </div>
    );
  }

  if (!events.length) {
    return (
      <div className="oc">
        {head}
        <div className="oc-empty">
          <strong>보낼 수 있는 행사가 없어요</strong>
          <span>섭외 요청은 시작 전이고 취소하지 않은 내 행사로 보내요. 행사를 먼저 등록해 주세요.</span>
        </div>
        <div className="offer-buttons is-end">
          <button
            type="button"
            className="secondary"
            onClick={onBack}
          >
            돌아가기
          </button>
          <button
            type="button"
            className="primary"
            onClick={onAddEvent}
          >
            행사 등록하러 가기
          </button>
        </div>
      </div>
    );
  }

  const feeValue = parseFee(fee);
  const feeOver = fee !== '' && feeValue === null;
  const length = messageLength(message);
  const tooLong = length > MESSAGE_MAX;
  const canSend = Boolean(chosen) && !lost && feeValue !== null && !tooLong && !busy;
  const range = feeText(artist.feeMin ?? null, artist.feeMax ?? null);

  return (
    <form
      className="oc offer-form"
      noValidate
      aria-labelledby={`${ids}-title`}
      onSubmit={async (e) => {
        e.preventDefault();
        if (!canSend) return;
        setBusy(true);
        setFailure(null);
        try {
          const offer = await api.sendOffer(chosen.id, { artistId: artist.artistId, fee: feeValue, message }, card);
          notify?.('섭외 요청을 보냈어요.');
          setSent({ offer, event: chosen });
        } catch (error) {
          setFailure(offerErrorOf(error, 'organizer'));
        } finally {
          setBusy(false);
        }
      }}
    >
      {head}
      <p className="oc-lead">내 행사 가운데 시작 전이고 취소하지 않은 행사로 보낼 수 있어요.</p>
      <fieldset className="oc-pick">
        <legend>어느 행사에 섭외할까요?</legend>
        {/* 행사가 많아도 출연료·메시지 칸이 밀리지 않게 목록 안에서만 스크롤 */}
        <div
          className="oc-events"
          ref={listRef}
          tabIndex={-1}
        >
          {events.map((event) => (
            <label
              key={event.id}
              className={`oc-event${chosen?.id === event.id ? ' is-chosen' : ''}`}
              data-chosen={chosen?.id === event.id}
            >
              <input
                type="radio"
                name={`${ids}-event`}
                value={event.id}
                checked={chosen?.id === event.id}
                onChange={() => setEventId(event.id)}
              />
              <span>
                <strong>{event.name}</strong>
                <small>{eventOptionText(event)}</small>
              </span>
            </label>
          ))}
        </div>
        {lost && (
          <p
            className="offer-error"
            role="alert"
          >
            고른 행사로는 더 보낼 수 없어요. 그사이 시작했거나 취소된 행사예요. 다른 행사를 골라 주세요.
          </p>
        )}
        <small className="oc-count">
          행사 {events.length}개{events.length > 3 ? '. 목록 안에서 내려 더 볼 수 있어요.' : ''} 가까운 날짜가 먼저예요.
        </small>
      </fieldset>
      <label htmlFor={`${ids}-fee`}>출연료</label>
      <div className="offer-input">
        <input
          id={`${ids}-fee`}
          inputMode="numeric"
          autoComplete="off"
          value={fee}
          placeholder="예: 500,000"
          required
          aria-describedby={`${ids}-fee-help`}
          aria-invalid={feeOver || undefined}
          onChange={(e) => setFee(feeInputText(e.target.value))}
        />
        <span aria-hidden="true">원</span>
      </div>
      <small
        id={`${ids}-fee-help`}
        className={`offer-help ${feeOver ? 'is-over' : ''}`}
      >
        {feeOver
          ? '출연료는 0원~10억 원 사이의 숫자로 적어 주세요.'
          : [
              feeValue !== null ? `${wonText(feeValue)}.` : '',
              range ? `이 아티스트가 적은 출연료는 ${range}이에요.` : '',
              '협의를 위한 금액이고 결제가 아니에요.',
            ]
              .filter(Boolean)
              .join(' ')}
      </small>
      <label htmlFor={`${ids}-message`}>메시지 (선택)</label>
      <textarea
        id={`${ids}-message`}
        rows={4}
        value={message}
        placeholder="공연 시간, 무대, 준비해 드릴 것을 적어 주세요."
        aria-describedby={`${ids}-count`}
        aria-invalid={tooLong || undefined}
        onChange={(e) => setMessage(e.target.value)}
      />
      <small
        id={`${ids}-count`}
        className={`offer-count ${tooLong ? 'is-over' : ''}`}
      >
        {length.toLocaleString('ko-KR')}/{MESSAGE_MAX.toLocaleString('ko-KR')}
      </small>
      {failure && (
        <div
          className="offer-alert"
          role="alert"
        >
          <p>{failure.message}</p>
        </div>
      )}
      <div className="offer-buttons is-end">
        <button
          type="button"
          className="secondary"
          disabled={busy}
          onClick={onBack}
        >
          돌아가기
        </button>
        <button
          type="submit"
          className="primary"
          disabled={!canSend}
        >
          {busy ? '보내는 중' : '섭외 요청 보내기'}
        </button>
      </div>
      <small className="oc-note">보낸 뒤에는 출연료와 메시지를 고칠 수 없어요. 고치려면 취소하고 다시 보내요.</small>
    </form>
  );
}
