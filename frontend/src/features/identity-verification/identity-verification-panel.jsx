import { useId, useRef, useState } from 'react';
import Tag from '../../components/common/tag.jsx';
import {
  BEFORE_WINDOW_NOTE,
  DEMO_NOTE,
  TEST_CHANNEL_HINT,
  recheckUntil,
  verifiedLine,
} from './identity-verification-rules.js';
import { useIdentityVerification } from './use-identity-verification.js';
import './identity-verification.css';

// 마이페이지 '검증 현황'의 "실명 본인확인" 줄 (NSU-149, 계약 docs/api/08_identity_verification.md §6)
// 아티스트만 보인다. 상태와 요청은 use-identity-verification.js, 문구와 판단 규칙은 identity-verification-rules.js에 있다.
// isDemo: 체험 모드. 본인확인이 없으므로 안내만 보인다
const BUSY_TEXT = {
  start: '본인확인을 준비하고 있어요.',
  window: '본인확인 창이 열려 있어요. 창에서 끝까지 마쳐 주세요.',
  complete: '본인확인 결과를 확인하고 있어요.',
};

export default function IdentityVerificationRow({ isDemo }) {
  const state = useIdentityVerification({ enabled: !isDemo });
  const { status, loadError, busy, notice, recheck } = state;
  // 창을 열기 전 안내를 펼쳤는지
  const [confirming, setConfirming] = useState(false);
  const openButtonRef = useRef(null);
  const confirmButtonRef = useRef(null);
  const ids = useId();

  const isVerified = Boolean(status?.isVerified);
  const canStart = !isDemo && status && !isVerified;

  function openWindow() {
    setConfirming(false);
    state.begin();
  }

  return (
    <div className="idv">
      <div className="verification-row">
        <span id={`${ids}-name`}>실명 본인확인</span>
        {isDemo && <Tag tone="subtle">체험 모드에서는 없음</Tag>}
        {!isDemo && !status && !loadError && <Tag tone="subtle">불러오는 중</Tag>}
        {!isDemo && loadError && !status && <Tag tone="subtle">알 수 없음</Tag>}
        {isVerified && <Tag>실명 본인확인 완료</Tag>}
        {canStart && !confirming && (
          <button
            ref={openButtonRef}
            type="button"
            className="secondary small"
            aria-describedby={`${ids}-name`}
            disabled={busy !== null}
            onClick={() => {
              setConfirming(true);
              setTimeout(() => confirmButtonRef.current?.focus(), 0);
            }}
          >
            {recheck ? '처음부터 다시 받기' : '본인확인 받기'}
          </button>
        )}
      </div>

      {isDemo && <p className="idv-hint">{DEMO_NOTE}</p>}
      {isVerified && verifiedLine(status.verifiedAt) && <p className="idv-hint">{verifiedLine(status.verifiedAt)}</p>}

      {loadError && (
        <div className="idv-line">
          <p
            className="error"
            role="alert"
          >
            {loadError}
          </p>
          <button
            type="button"
            className="text-button"
            disabled={busy !== null}
            onClick={state.reload}
          >
            다시 불러오기
          </button>
        </div>
      )}

      {canStart && confirming && (
        <div
          className="idv-box"
          role="group"
          aria-labelledby={`${ids}-before`}
        >
          <p
            id={`${ids}-before`}
            className="idv-warning"
          >
            {BEFORE_WINDOW_NOTE}
          </p>
          <p>{TEST_CHANNEL_HINT}</p>
          <div className="idv-actions">
            <button
              ref={confirmButtonRef}
              type="button"
              className="primary small"
              disabled={busy !== null}
              onClick={openWindow}
            >
              테스트 창 열기
            </button>
            <button
              type="button"
              className="secondary small"
              onClick={() => {
                setConfirming(false);
                setTimeout(() => openButtonRef.current?.focus(), 0);
              }}
            >
              취소
            </button>
          </div>
        </div>
      )}

      {busy && busy !== 'load' && (
        <p
          className="idv-hint"
          role="status"
        >
          {BUSY_TEXT[busy]}
        </p>
      )}

      {notice && (
        <p
          className={`idv-notice ${notice.tone === 'error' ? 'error' : 'ok'}`}
          role={notice.tone === 'error' ? 'alert' : 'status'}
        >
          {notice.text}
        </p>
      )}

      {recheck && !isVerified && (
        <div className="idv-line">
          <button
            type="button"
            className="secondary small"
            disabled={busy !== null}
            onClick={state.recheckNow}
          >
            다시 확인
          </button>
          {recheckUntil(recheck.expiresAt) && <span className="idv-hint">{recheckUntil(recheck.expiresAt)}</span>}
        </div>
      )}
    </div>
  );
}
