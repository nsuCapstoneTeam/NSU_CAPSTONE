import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { formatWait } from '../api/auth-api.js';
import { laterUnlock } from '../signup-rules.js';

// 회원가입 화면(아티스트·행사 관계자)에서 같이 쓰는 입력 부품
// - CodeVerification: 휴대폰·이메일 인증 칸
// - SignupMissingCard: 가입 버튼을 눌렀을 때 빠진 필수 항목 안내 카드
// - LabelText / RequiredMark / RequiredNote: 라벨 글자, 필수 표시(*)와 안내 문구

// 휴대폰 또는 이메일 인증 칸
// 인증번호 요청 → 타이머 → 숫자 6자리 확인
// 번호·주소를 바꾸면 인증을 처음부터 다시 진행
//
// 선택 옵션 (넘기지 않으면 예전 체험용 동작 그대로라 행사 관계자 화면은 바뀌지 않음)
// - onSend: 인증번호를 보낼 때 부를 함수 (예: authApi.sendEmailCode). 실패하면 오류 문구를 보여 줌
// - onConfirm(code): 인증번호를 확인할 때 부를 함수. 실패하면 오류 문구를 보여 줌
// - ttlSeconds: 인증번호 유효시간 (기본 60초) / resendSeconds: 다시 받기까지 기다릴 시간 (기본 = 유효시간)
// - locked: true면 이메일·번호를 바꿀 수 없음 (가입 세션을 만든 뒤)
// - demo: false면 '체험용' 안내 문구를 빼고 실제 발송 기준으로 안내
//
// 요청 제한 응답의 Retry-After (ADR demo_environment/00 §4, NSU-211)
// - 발송·확인 오류에 Retry-After가 있으면 발송 버튼을 그 시간만큼 잠금 (발송에 한 번도 성공하지 않았어도)
// - 잠금은 남은 초를 줄이지 않고 '풀리는 시각'으로 저장. 숨은 탭에서 타이머가 늦어져도 제때 풀림.
//   이미 잠겨 있으면 새 시각이 더 늦을 때만 바꿈 (laterUnlock)
// - 발송이 VERIFICATION_REQUEST_LIMIT_EXCEEDED면 인증번호 칸을 엶 (이미 받은 번호로 확인할 수 있게).
//   유효시간이 남은 타이머는 두고, 없으면 타이머 없이 엶 (만료는 서버 응답이 정함)
const twoDigits = (n) => String(n).padStart(2, '0');
const clock = (s) => `${twoDigits(Math.floor(s / 60))}:${twoDigits(s % 60)}`;
// 버튼에 보일 남은 시간: 1시간 미만은 00:00, 그 이상은 "H시간 M분"
const waitLabel = (s) => (s < 3600 ? clock(s) : formatWait(s));

export function CodeVerification({
  kind,
  id,
  value,
  onValueChange,
  verified,
  setVerified,
  invalid,
  notify,
  onSend,
  onConfirm,
  ttlSeconds = 60,
  resendSeconds = ttlSeconds,
  locked = false,
  demo = true,
}) {
  const isPhone = kind === 'phone';
  const title = isPhone ? '휴대폰 인증' : '이메일 인증';
  const [codeRequested, setCodeRequested] = useState(false);
  // expiresAt: 인증번호 유효시간이 끝나는 시각(ms, 타이머 없이 열었으면 null)
  // unlockAt: 발송 버튼이 풀리는 시각(ms, 잠금 없으면 null). now: 남은 시간을 계산할 지금 시각(1초마다 갱신)
  const [expiresAt, setExpiresAt] = useState(null);
  const [unlockAt, setUnlockAt] = useState(null);
  const [now, setNow] = useState(() => Date.now());
  const [code, setCode] = useState('');
  // busy: 서버 응답을 기다리는 중인 동작 ('send' | 'confirm' | '')
  const [busy, setBusy] = useState('');
  const [error, setError] = useState('');
  const left = (at) => (at ? Math.max(0, Math.ceil((at - now) / 1000)) : 0);
  // seconds: 인증번호 남은 유효시간, cooldown: 다시 받기까지 남은 시간
  const seconds = left(expiresAt);
  const cooldown = left(unlockAt);
  const expired = codeRequested && expiresAt !== null && seconds === 0 && !verified;

  // 남은 시간이 있는 동안 1초마다 지금 시각을 갱신 (완료되거나 둘 다 0초가 되면 멈춤)
  useEffect(() => {
    if (verified || (seconds <= 0 && cooldown <= 0)) return undefined;
    const timer = window.setTimeout(() => setNow(Date.now()), 1000);
    return () => window.clearTimeout(timer);
  }, [verified, seconds, cooldown, now]);

  // 이 칸이 화면에 있는지: 세션이 바뀌어 칸이 사라진 뒤 온 응답은 알림을 띄우지 않음
  // useLayoutEffect: 칸을 지우는 커밋 안에서 바로 false가 되게 (useEffect 정리는 커밋 뒤에 늦게 돌아 그 사이 응답이 지나갈 수 있음)
  const alive = useRef(false);
  useLayoutEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);
  const say = (message) => {
    if (alive.current) notify(message);
  };

  // 요청 제한 응답의 Retry-After(초)만큼 발송 버튼을 잠금. 이미 더 늦게까지 잠겨 있으면 그대로
  function lockFor(retryAfterSeconds) {
    if (!retryAfterSeconds) return;
    const at = Date.now();
    setNow(at);
    setUnlockAt((saved) => laterUnlock(saved, at + retryAfterSeconds * 1000));
  }

  function changeValue(next) {
    if (locked) return;
    onValueChange(next);
    setCodeRequested(false);
    setExpiresAt(null);
    setUnlockAt(null);
    setCode('');
    setError('');
    setVerified(false);
  }

  async function requestCode() {
    const valid = isPhone
      ? /^010\d{8}$/.test(value.replace(/\D/g, ''))
      : /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value);
    if (!valid) {
      notify(
        isPhone
          ? '010으로 시작하는 휴대폰 번호 11자리를 입력해 주세요.'
          : '이메일 주소 형식을 확인해 주세요.',
      );
      document.getElementById(id)?.focus();
      return;
    }
    setError('');
    // 서버에 보내기: 기다리는 동안 버튼을 잠그고, 실패하면 안내 후 멈춤
    if (onSend) {
      setBusy('send');
      try {
        await onSend();
      } catch (e) {
        setError(e?.message || '인증번호를 보내지 못했어요.');
        lockFor(e?.retryAfterSeconds);
        // 발송 한도: 앞서 보낸 번호를 받았을 수 있으니 입력칸을 엶. 유효시간이 남은 타이머는 그대로
        if (e?.code === 'VERIFICATION_REQUEST_LIMIT_EXCEEDED') {
          const at = Date.now();
          setNow(at);
          setCodeRequested(true);
          setExpiresAt((saved) => (saved && saved > at ? saved : null));
        }
        return;
      } finally {
        setBusy('');
      }
    }
    const at = Date.now();
    setNow(at);
    setCodeRequested(true);
    setVerified(false);
    setExpiresAt(at + ttlSeconds * 1000);
    setUnlockAt((saved) => laterUnlock(saved, at + resendSeconds * 1000));
    setCode('');
    say(
      demo
        ? `체험용 ${title} 입력칸을 열었습니다. 실제 인증번호는 발송되지 않습니다.`
        : `인증번호를 보냈어요. ${Math.round(ttlSeconds / 60)}분 안에 입력해 주세요.`,
    );
  }

  async function confirmCode() {
    if (expired) {
      notify('인증 시간이 만료되었습니다. 인증번호를 다시 요청해 주세요.');
      return;
    }
    if (!/^\d{6}$/.test(code)) {
      notify('인증번호 숫자 6자리를 입력해 주세요.');
      return;
    }
    setError('');
    if (onConfirm) {
      setBusy('confirm');
      try {
        await onConfirm(code);
      } catch (e) {
        setError(e?.message || '인증번호를 확인하지 못했어요.');
        // 하루 확인 한도: 같은 받는 곳은 발송도 막히므로 발송 버튼도 잠금
        lockFor(e?.retryAfterSeconds);
        return;
      } finally {
        setBusy('');
      }
    }
    if (!alive.current) return;
    setVerified(true);
    say(demo ? `체험용 ${title}이 완료되었습니다.` : `${title}이 완료되었습니다.`);
  }

  // 요청 버튼 문구: 인증 완료 / 보내는 중 / 다시 받기까지 남은 시간 / 재전송 / 요청
  const sendLabel = verified
    ? '인증 완료'
    : busy === 'send'
      ? '보내는 중…'
      : cooldown > 0
        ? `${waitLabel(cooldown)} 후 ${codeRequested ? '재전송' : '요청'}`
        : codeRequested
          ? '인증번호 재전송'
          : '인증번호 요청';

  // 안내 문구 (오류가 있으면 오류를 먼저 보여 줌)
  const note = verified
    ? `${title}이 완료되었습니다.${demo ? ' (체험용)' : ''}`
    : error
      ? error
      : expired
        ? '인증 시간이 만료되었습니다. 인증번호를 다시 요청해 주세요.'
        : codeRequested
          ? resendSeconds !== ttlSeconds
            ? `유효시간 ${Math.round(ttlSeconds / 60)}분 안에 입력해 주세요. ${resendSeconds}초 뒤부터 다시 받을 수 있어요.${demo ? ' (체험: 숫자 6자리면 통과)' : ''}`
            : '인증번호 유효시간 만료 후 재전송 버튼을 눌러주세요.'
          : demo
            ? '현재는 화면 체험용이며 실제 인증번호는 발송되지 않습니다.'
            : `인증번호 요청을 누르면 ${isPhone ? '문자' : '메일'}로 숫자 6자리를 보내 드려요.`;

  return (
    <fieldset className="signup-verification">
      <legend>{title}</legend>
      <div className="signup-verification-card">
        <label>
          <LabelText required>{isPhone ? '휴대폰 번호' : '이메일'}</LabelText>
          <span className="signup-verification-row">
            <input
              id={id}
              required
              readOnly={locked}
              type={isPhone ? 'tel' : 'email'}
              inputMode={isPhone ? 'tel' : 'email'}
              autoComplete={isPhone ? 'tel-national' : 'email'}
              value={value}
              onChange={(e) =>
                changeValue(
                  isPhone ? e.target.value.replace(/[^0-9-]/g, '') : e.target.value,
                )
              }
              placeholder={isPhone ? '010-1234-5678' : 'name@example.com'}
              aria-invalid={invalid}
              aria-describedby={`${id}-note`}
            />
            <button
              type="button"
              onClick={requestCode}
              disabled={Boolean(busy) || cooldown > 0 || verified}
            >
              {sendLabel}
            </button>
          </span>
        </label>

        {/* 인증번호 요청 후에만 인증번호 입력칸 표시 */}
        {codeRequested && !verified && (
          <label>
            인증번호
            {/* 유효시간과 재요청 시간이 다를 때만 남은 유효시간을 따로 표시 (화면낭독기에는 매초 읽히지 않게 숨김) */}
            {resendSeconds !== ttlSeconds && expiresAt !== null && !expired && (
              <span className="signup-verification-timer" aria-hidden="true">
                남은 시간 {clock(seconds)}
              </span>
            )}
            <span className="signup-verification-row">
              <input
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={6}
                disabled={expired}
                value={code}
                onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))}
                placeholder="숫자 6자리"
                aria-describedby={`${id}-note`}
              />
              <button type="button" onClick={confirmCode} disabled={Boolean(busy)}>
                {busy === 'confirm' ? '확인 중…' : '인증 확인'}
              </button>
            </span>
          </label>
        )}

        {/* 인증 상태 안내 문구 */}
        <p
          id={`${id}-note`}
          className={verified ? 'is-complete' : error || expired ? 'is-expired' : ''}
          role="status"
        >
          {note}
        </p>
      </div>
    </fieldset>
  );
}

// 빠진 항목 안내 카드: 가입 버튼을 눌렀는데 빠진 항목이 있을 때 화면 오른쪽 아래에 표시
// 항목을 누르면 해당 칸으로 이동하고, 입력할 때마다 목록이 줄어듦
// titleRef: 가입 실패 시 포커스를 받을 제목 (화면낭독기가 바로 읽도록)
export function SignupMissingCard({ idPrefix, missing, titleRef, onClose, onGo, submitId }) {
  const titleId = `${idPrefix}-missing-title`;
  return (
    <aside
      className={`signup-missing ${missing.length ? '' : 'is-ready'}`}
      role="status"
      aria-live="polite"
      aria-labelledby={titleId}
    >
      <button
        type="button"
        className="signup-missing-close"
        aria-label="안내 닫기"
        onClick={onClose}
      >
        ×
      </button>
      {missing.length ? (
        <>
          <strong id={titleId} ref={titleRef} tabIndex={-1}>
            아직 입력하지 않은 항목이 {missing.length}개 있어요
          </strong>
          <p>항목을 누르면 해당 칸으로 이동해요.</p>
          <ul>
            {missing.map((item) => (
              <li key={item.id}>
                <button type="button" onClick={() => onGo(item.id)}>
                  {item.label}
                </button>
              </li>
            ))}
          </ul>
        </>
      ) : (
        <>
          <strong id={titleId} ref={titleRef} tabIndex={-1}>
            ✓ 필수 항목을 모두 입력했어요
          </strong>
          <button
            type="button"
            className="signup-missing-go"
            onClick={() => onGo(submitId)}
          >
            가입 버튼으로 이동
          </button>
        </>
      )}
    </aside>
  );
}

// 필수 항목 표시: 라벨 옆 빨간 *
// 화면낭독기는 입력칸의 required로 '필수'를 읽으므로 *는 읽지 않게 숨김
export function RequiredMark() {
  return (
    <span className="signup-required" aria-hidden="true">
      *
    </span>
  );
}

// 폼 위쪽 안내: "* 표시는 필수 항목이에요."
export function RequiredNote() {
  return (
    <p className="signup-required-note">
      <span className="signup-required">*</span> 표시는 필수 항목이에요.
    </p>
  );
}

// 입력칸 라벨 글자 (+ 필수면 *)
// 라벨이 세로 배치(flex column)라서, 글자와 *를 한 덩어리로 묶어야 같은 줄에 나옴
export function LabelText({ children, required = false }) {
  return (
    <span className="signup-label-text">
      {children}
      {required && <RequiredMark />}
    </span>
  );
}
