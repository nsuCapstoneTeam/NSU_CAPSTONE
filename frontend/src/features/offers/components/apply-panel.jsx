import { useEffect, useId, useState } from 'react';
import { offersApi } from '../offers-api.js';
import {
  MESSAGE_MAX,
  applyStateOf,
  feeInputText,
  hasStarted,
  messageLength,
  momentText,
  offerErrorOf,
  parseFee,
  wonText,
} from '../offers.js';
import { useOffers } from '../use-offers.js';
import './offers.css';

// 행사 상세 오른쪽 [지원하기] 칸 (계약 docs/api/22_offers.md §9, NSU-265, Figma '지원·섭외 요청 시안')
// 들어올 때 이 행사와 주고받은 섭외 건을 읽어(GET /me/offers?eventId=) 상태별로 보여 준다.
//   처음 → [이 행사에 지원하기] → 출연료·메시지 → [지원 보내기]
//   지원함 → [지원 취소], 받은 섭외 요청 → [거절], 거절됨 → 다시 지원할 수 없다는 안내
// 보내기는 다시 보내지 않는다. 응답을 못 받으면 상태를 다시 읽는다 (§6)
//   event: 행사 상세 값 (events-api 모양: id, status, date, startTime)
//   role: 'artist' | 'organizer' | null(로그인 안 함)
//   onMyPage(tab): 마이페이지 탭으로 (본인확인·프로필·섭외 요청)
//   onLogin: 로그인 화면으로
export default function ApplyPanel({ event, role, onMyPage, onLogin, notify, api = offersApi }) {
  const isArtist = role === 'artist';
  const offers = useOffers({ api, enabled: isArtist, eventId: event.id });
  const { reload, apply } = offers;
  useEffect(() => {
    reload();
  }, [reload]);

  const [open, setOpen] = useState(false);
  const [fee, setFee] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  // 보내기·취소·거절 실패 안내 { message, action }
  const [failure, setFailure] = useState(null);
  // [지원 취소]·[거절]을 한 번 더 확인하는 섭외 건 ID (다시 읽어 다른 건이 되면 확인창을 닫은 것으로 봄)
  const [confirmingId, setConfirmingId] = useState(null);
  const ids = useId();

  if (!role) {
    return (
      <>
        <button
          type="button"
          className="primary full"
          onClick={onLogin}
        >
          아티스트로 로그인하고 지원하기
        </button>
        <small>지원은 아티스트 계정으로 할 수 있어요.</small>
      </>
    );
  }
  if (!isArtist) return <small>지원은 아티스트 계정으로 보낼 수 있어요.</small>;

  if (offers.status === 'idle' || offers.status === 'loading') {
    return <small role="status">지원 상태를 확인하는 중이에요.</small>;
  }
  if (offers.status === 'error' && !offers.items.length) {
    return (
      <>
        <p
          className="offer-error"
          role="alert"
        >
          {offers.error}
        </p>
        <button
          type="button"
          className="secondary full"
          onClick={reload}
        >
          다시 불러오기
        </button>
      </>
    );
  }

  const state = applyStateOf(offers.items);
  // 다시 읽기에 실패해 앞서 받은 상태를 보여 주는 중: 오류와 [다시 불러오기]를 함께 보임 (취소·거절 뒤 확인 실패 포함)
  const staleBox = offers.status === 'error' && (
    <div
      className="offer-alert"
      role="alert"
    >
      <p>{offers.error} 아래는 마지막으로 불러온 상태예요.</p>
      <button
        type="button"
        className="secondary"
        onClick={reload}
      >
        다시 불러오기
      </button>
    </div>
  );
  const isServer = api.mode === 'server';
  // 체험 행사는 지난 날짜의 예시라 시작 여부를 보지 않음 (최종 판정은 서버, §5)
  const closedEvent = event.status === 'CANCELLED' ? '취소된 행사라 지원할 수 없어요.' : isServer && hasStarted(event) ? '이미 시작한 행사라 지원할 수 없어요.' : '';

  // work: 요청을 보내고 목록에 반영할 변화(applyResult)를 돌려줌
  async function run(work, { success } = {}) {
    setBusy(true);
    setFailure(null);
    try {
      apply(await work());
      setOpen(false);
      setConfirmingId(null);
      if (success) notify?.(success);
      await reload();
    } catch (error) {
      const result = offerErrorOf(error);
      setFailure(result);
      setConfirmingId(null);
      if (result.action === 'reload') await reload();
    } finally {
      setBusy(false);
    }
  }

  const failureBox = failure && (
    <div
      className={`offer-alert ${failure.action === 'identity' || failure.action === 'profile' ? 'is-warn' : ''}`}
      role="alert"
    >
      <p>{failure.message}</p>
      {(failure.action === 'identity' || failure.action === 'profile') && (
        <button
          type="button"
          className="primary full"
          onClick={() => onMyPage?.('profile')}
        >
          {failure.action === 'identity' ? '본인확인 하러 가기' : '프로필 만들러 가기'}
        </button>
      )}
    </div>
  );

  // 이미 주고받은 섭외 건
  if (state.kind !== 'none') {
    const { offer } = state;
    const offered = state.kind === 'offered';
    const rejected = state.kind === 'rejected';
    const head = offered ? '섭외 요청이 왔어요' : rejected ? '행사 관계자가 거절했어요' : '내 지원';
    const when = offered
      ? `행사 관계자가 ${momentText(offer.createdAt)}에 보냈어요.`
      : rejected
        ? `${momentText(offer.closedAt ?? offer.createdAt)}에 거절됐어요.`
        : `${momentText(offer.createdAt)}에 보냈어요.`;
    const status = offered ? 'REJECTED' : 'CANCELLED';
    const close = async () => {
      await (offered ? api.reject(offer.id) : api.cancel(offer.id));
      return { type: 'closed', offerId: offer.id, status, at: new Date().toISOString() };
    };
    return (
      <div className="offer-state">
        {staleBox}
        <p className="offer-state-head">
          <span className={`offer-badge is-${offered || state.kind === 'applied' ? 'sent' : 'rejected'}`}>
            {offered || state.kind === 'applied' ? '진행 중' : '거절됨'}
          </span>
          <strong>{head}</strong>
        </p>
        <small className="offer-when">{when}</small>
        <dl className="offer-summary">
          <div>
            <dt>{offered ? '제안한 출연료' : '출연료'}</dt>
            <dd className="offer-fee">{wonText(offer.fee)}</dd>
          </div>
          {offer.message && !rejected && (
            <div>
              <dt>메시지</dt>
              <dd className="offer-message">{offer.message}</dd>
            </div>
          )}
        </dl>
        {failureBox}
        {!rejected &&
          (confirmingId === offer.id ? (
            <div
              className="offer-confirm"
              role="group"
              aria-label={offered ? '섭외 요청 거절 확인' : '지원 취소 확인'}
            >
              <p>{offered ? '이 섭외 요청을 거절할까요? 거절하면 되돌릴 수 없어요.' : '지원을 취소할까요? 다시 지원하면 새 지원으로 보내져요.'}</p>
              <div className="offer-buttons">
                <button
                  type="button"
                  className="secondary"
                  disabled={busy}
                  onClick={() => setConfirmingId(null)}
                >
                  그대로 두기
                </button>
                <button
                  type="button"
                  className="primary offer-danger-fill"
                  disabled={busy}
                  onClick={() => run(close, { success: offered ? '섭외 요청을 거절했어요.' : '지원을 취소했어요.' })}
                >
                  {busy ? '보내는 중' : offered ? '거절하기' : '취소하기'}
                </button>
              </div>
            </div>
          ) : (
            <div className="offer-buttons">
              <button
                type="button"
                className="secondary offer-danger"
                onClick={() => setConfirmingId(offer.id)}
              >
                {offered ? '거절' : '지원 취소'}
              </button>
              {offered && (
                <button
                  type="button"
                  className="secondary"
                  onClick={() => onMyPage?.('requests')}
                >
                  섭외 요청 탭에서 보기
                </button>
              )}
            </div>
          ))}
        <small>
          {offered
            ? '요청이 진행 중일 때는 따로 지원하지 않아도 돼요. 수락과 대화는 아직 준비 중이에요.'
            : rejected
              ? '거절된 행사에는 다시 지원할 수 없어요. 다른 행사를 찾아보세요.'
              : '결과는 마이페이지 섭외 요청의 [내 지원]에서도 볼 수 있어요.'}
        </small>
      </div>
    );
  }

  if (closedEvent) {
    return (
      <>
        {staleBox}
        <small>{closedEvent}</small>
      </>
    );
  }

  if (!open) {
    return (
      <>
        {staleBox}
        {failureBox}
        <button
          type="button"
          className="primary full"
          onClick={() => {
            setOpen(true);
            setFailure(null);
          }}
        >
          이 행사에 지원하기
        </button>
        <small>지원하면 행사 관계자가 내 프로필과 확인 항목을 볼 수 있어요.</small>
      </>
    );
  }

  const feeValue = parseFee(fee);
  const feeOver = fee !== '' && feeValue === null;
  const length = messageLength(message);
  const tooLong = length > MESSAGE_MAX;
  const canSend = feeValue !== null && !tooLong && !busy;
  return (
    <form
      className="offer-form"
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        if (!canSend) return;
        run(async () => ({ type: 'created', offer: await api.apply(event.id, { fee: feeValue, message }) }), { success: '지원을 보냈어요.' });
      }}
    >
      {staleBox}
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
          : `${feeValue !== null ? `${wonText(feeValue)}. ` : ''}협의를 위한 금액이고 결제가 아니에요.`}
      </small>
      <label htmlFor={`${ids}-message`}>메시지 (선택)</label>
      <textarea
        id={`${ids}-message`}
        rows={4}
        value={message}
        placeholder="공연 가능한 시간, 가져갈 장비, 연락 방법을 적어 주세요."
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
      {failureBox}
      <div className="offer-buttons">
        <button
          type="button"
          className="secondary"
          disabled={busy}
          onClick={() => {
            setOpen(false);
            setFailure(null);
          }}
        >
          닫기
        </button>
        <button
          type="submit"
          className="primary"
          disabled={!canSend}
        >
          {busy ? '보내는 중' : '지원 보내기'}
        </button>
      </div>
      <small>보낸 뒤에는 출연료와 메시지를 고칠 수 없어요. 고치려면 취소하고 다시 보내요.</small>
    </form>
  );
}
