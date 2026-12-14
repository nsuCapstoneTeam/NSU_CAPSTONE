import { useId, useRef, useState } from 'react';
import { CONSENT_CHECKBOX, CONSENT_INTRO, CONSENT_NOTES, CONSENT_ROWS } from './ai-analysis-consent.js';
import { TURN_OFF_CONFIRM, formatConsentDate, reasonMessages } from './ai-recommendation-rules.js';
import './ai-recommendation.css';

// 마이페이지 '작업물' 메뉴 맨 위의 "AI 추천" 칸 (NSU-215, 계약 docs/api/13_ai_recommendation_settings.md)
// 켜기는 AI 분석 동의(ADR ai_recommendation_optin/00 부록 A)를 받은 뒤에만, 끄기는 확인한 뒤에만 보낸다.
// 상태와 요청은 use-ai-recommendation.js, 문구와 판단 규칙은 ai-recommendation-rules.js에 있다.
// "2026년 12월 10일에 동의하고 켰어요 (동의 문구 v1)". 날짜를 읽지 못하면 날짜 없이
function consentLine(consent) {
  const date = formatConsentDate(consent?.consentedAt);
  const version = consent?.version ? ` (동의 문구 ${consent.version})` : '';
  return `${date ? `${date}에 ` : ''}동의하고 켰어요${version}`;
}

// state: useAiRecommendation(userId)의 결과. 같은 메뉴의 곡 올리기 칸도 켜짐 여부를 읽어야 해서 메뉴(works-tab.jsx)가 만든다 (NSU-268)
// titleRef: 제목에 포커스를 옮길 때 (곡 올리기 칸의 [AI 추천 켜러 가기])
export default function AiRecommendationPanel({ state, titleRef }) {
  const { status, loadError, notice, busy, isDemo } = state;
  // 열린 확인 칸: 'consent'(켜기 동의) | 'off'(끄기 확인) | null
  const [open, setOpen] = useState(null);
  const [agreed, setAgreed] = useState(false);
  const [agreeError, setAgreeError] = useState(false);
  const checkboxRef = useRef(null);
  const ids = useId();

  const isOn = Boolean(status?.isTurnedOn);
  const reasons = reasonMessages(status);

  function closeBoxes() {
    setOpen(null);
    setAgreed(false);
    setAgreeError(false);
  }

  function pressSwitch() {
    if (open) return closeBoxes();
    setOpen(isOn ? 'off' : 'consent');
  }

  async function submitConsent(event) {
    event.preventDefault();
    if (!agreed) {
      setAgreeError(true);
      checkboxRef.current?.focus();
      return;
    }
    const result = await state.turnOn();
    // 409: 다른 곳에서 상태가 바뀌었으니 닫고, 다시 읽은 상태를 보고 다시 누르게 한다
    if (result.ok || result.code === 'AI_RECOMMENDATION_STATE_CHANGED') closeBoxes();
  }

  async function confirmOff() {
    await state.turnOff();
    closeBoxes();
  }

  return (
    <section
      className="panel ai-rec-panel"
      aria-labelledby={`${ids}-title`}
    >
      <div className="ai-rec-head">
        <h2
          id={`${ids}-title`}
          ref={titleRef}
          tabIndex={-1}
        >
          AI 추천
        </h2>
        {status && (
          <button
            type="button"
            role="switch"
            className="ai-rec-switch"
            aria-checked={isOn}
            aria-labelledby={`${ids}-title`}
            aria-describedby={`${ids}-state`}
            aria-expanded={open !== null}
            aria-controls={open ? `${ids}-box` : undefined}
            disabled={busy}
            onClick={pressSwitch}
          >
            <span
              className="ai-rec-track"
              aria-hidden="true"
            >
              <span className="ai-rec-knob" />
            </span>
            <span className="ai-rec-switch-text">{isOn ? '켜짐' : '꺼짐'}</span>
          </button>
        )}
      </div>
      <p>켜면 올린 곡을 AI가 분석해, 어울리는 행사를 찾는 행사 관계자에게 추천해요. 곡마다 따로 묻지 않아요.</p>
      {isDemo && (
        <p className="ai-rec-hint">
          체험용이에요. 켜고 끈 상태는 이 브라우저에만 저장되고, 곡이 서버에 없어 실제로 추천되지는 않아요.
        </p>
      )}

      {notice && (
        <p
          className={`ai-rec-notice ${notice.tone === 'error' ? 'error' : 'ok'}`}
          role={notice.tone === 'error' ? 'alert' : 'status'}
        >
          {notice.text}
        </p>
      )}

      {!status && !loadError && (
        <div
          className="ai-rec-skeleton"
          role="status"
          aria-label="AI 추천 설정을 불러오는 중"
        >
          <span />
          <span />
        </div>
      )}

      {loadError && (
        <div className="ai-rec-load-error">
          <p
            className="error"
            role="alert"
          >
            {status ? `${loadError} 아래는 마지막으로 확인한 상태예요.` : loadError}
          </p>
          <button
            type="button"
            className="secondary"
            disabled={busy}
            onClick={state.reload}
          >
            다시 불러오기
          </button>
        </div>
      )}

      {status && (
        <div
          id={`${ids}-state`}
          className="ai-rec-state"
        >
          {isOn ? (
            <>
              <p>{consentLine(status.consent)}</p>
              {status.isRecommendationEnabled ? (
                <p>올린 곡이 행사 추천에 쓰여요. 분석이 끝나지 않은 곡은 분석이 끝난 뒤부터 추천돼요.</p>
              ) : (
                <ul className="ai-rec-reasons">
                  {reasons.map((text) => (
                    <li key={text}>{text}</li>
                  ))}
                </ul>
              )}
            </>
          ) : (
            <p>꺼져 있어요. 켜기 전에는 올린 곡이 행사 추천에 쓰이지 않아요.</p>
          )}
        </div>
      )}

      {open === 'consent' && (
        <form
          id={`${ids}-box`}
          className="ai-rec-box"
          noValidate
          onSubmit={submitConsent}
        >
          <h3>AI 분석 동의</h3>
          <p>{CONSENT_INTRO}</p>
          <dl className="ai-rec-terms">
            {CONSENT_ROWS.map(([term, body]) => (
              <div key={term}>
                <dt>{term}</dt>
                <dd>{body}</dd>
              </div>
            ))}
          </dl>
          <ul className="ai-rec-notes">
            {CONSENT_NOTES.map((text) => (
              <li key={text}>{text}</li>
            ))}
          </ul>
          <label className="ai-rec-agree">
            <input
              ref={checkboxRef}
              type="checkbox"
              checked={agreed}
              aria-invalid={agreeError || undefined}
              aria-describedby={agreeError ? `${ids}-agree-error` : undefined}
              onChange={(event) => {
                setAgreed(event.target.checked);
                if (event.target.checked) setAgreeError(false);
              }}
            />
            <span>
              <strong>[필수]</strong> {CONSENT_CHECKBOX}
            </span>
          </label>
          {agreeError && (
            <p
              id={`${ids}-agree-error`}
              className="error"
            >
              동의해야 AI 추천을 켤 수 있어요.
            </p>
          )}
          <div className="ai-rec-actions">
            <button
              type="submit"
              className="primary"
              disabled={busy}
            >
              {busy ? '켜는 중…' : '동의하고 켜기'}
            </button>
            <button
              type="button"
              className="secondary"
              onClick={closeBoxes}
            >
              취소
            </button>
          </div>
        </form>
      )}

      {open === 'off' && (
        <div
          id={`${ids}-box`}
          className="ai-rec-box ai-rec-confirm"
          role="group"
          aria-label="AI 추천 끄기 확인"
        >
          <p>{TURN_OFF_CONFIRM}</p>
          <div className="ai-rec-actions">
            <button
              type="button"
              className="secondary danger"
              disabled={busy}
              onClick={confirmOff}
            >
              {busy ? '끄는 중…' : '끄기'}
            </button>
            <button
              type="button"
              className="secondary"
              onClick={closeBoxes}
            >
              취소
            </button>
          </div>
        </div>
      )}
    </section>
  );
}
