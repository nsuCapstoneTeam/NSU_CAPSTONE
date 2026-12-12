import { useEffect, useId, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import { artistTrustPath, openInApp } from '../../routes.js';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import VerifiedBadge from '../my-page/components/verified-badge.jsx';
import { badgeView } from '../my-page/verification-badge.js';
import { createTrustProfileApi, verificationItemsOf } from './trust-profile-api.js';
import { DEMO_ARTISTS, DISPLAY_ONLY_NOTE, copyrightNotes, demoTrustProfile, trustErrorView } from './trust-profile-view.js';
import './trust-profile.css';

// 행사 관계자가 보는 아티스트 확인 항목 (NSU-198, 계약 docs/api/01_trust_profile.md, 시연 5단계)
// 주소 /artists/{artistId}/trust로 연다. 아티스트를 찾는 화면용 API가 없어 주소에 담은 ID를 쓴다
// 이행률(reliability)·riskSignals·아티스트 프로필 본문은 시연 범위 밖이라 보이지 않는다
//   onBack: 아티스트 매칭으로, onLogin: 로그인 시간이 지났을 때
const serverApi = createTrustProfileApi({ authHeader: () => tokenStore.authHeader() });
// 이 API에는 체험 모드가 없다. 체험 모드에서는 예시 아티스트를 보인다 (trust-profile-view.js)
const defaultLoad = AUTH_API_MODE === 'server' ? (id) => serverApi.getTrustProfile(id) : demoTrustProfile;

export default function TrustProfilePage({ artistId, onBack, onLogin, load = defaultLoad, isDemo = AUTH_API_MODE !== 'server' }) {
  // { status: 'loading' | 'ready' | 'error', profile, code, httpStatus }
  const [state, setState] = useState({ status: 'loading', profile: null, code: null, httpStatus: 0 });
  // 다시 불러오기를 누를 때마다 올려 효과를 다시 돌린다
  const [attempt, setAttempt] = useState(0);
  const ids = useId();

  useEffect(() => {
    let cancelled = false;
    load(artistId).then(
      (profile) => {
        if (!cancelled) setState({ status: 'ready', profile, code: null, httpStatus: 0 });
      },
      (error) => {
        if (!cancelled) {
          setState({ status: 'error', profile: null, code: error?.code ?? 'UNKNOWN_ERROR', httpStatus: error?.status ?? 0 });
        }
      },
    );
    return () => {
      cancelled = true;
    };
  }, [load, artistId, attempt]);

  const items = state.profile ? verificationItemsOf(state.profile) : null;
  const view = items ? badgeView(items) : null;
  const error = state.status === 'error' ? trustErrorView(state.code, state.httpStatus) : null;

  return (
    <section
      className="tp-page"
      aria-labelledby={`${ids}-title`}
    >
      <button
        type="button"
        className="text-button tp-back"
        onClick={onBack}
      >
        <Icon
          name="chevron-left"
          size={16}
        />
        아티스트 매칭으로 돌아가기
      </button>

      <header className="tp-head">
        <h1
          id={`${ids}-title`}
          tabIndex={-1}
        >
          아티스트 확인 항목
        </h1>
        <p>이 아티스트에 대해 확인이 끝난 항목이에요. {DISPLAY_ONLY_NOTE}</p>
      </header>

      <div className="panel tp-card">
        {state.status === 'loading' && <p className="tp-muted">확인 항목을 불러오는 중이에요.</p>}

        {error && (
          <div
            className="tp-error"
            role="alert"
          >
            <p className="tp-error-message">{error.message}</p>
            {error.hint && <p className="tp-muted">{error.hint}</p>}
            {error.action === 'retry' && (
              <button
                type="button"
                className="secondary tp-small"
                onClick={() => {
                  setState({ status: 'loading', profile: null, code: null, httpStatus: 0 });
                  setAttempt((n) => n + 1);
                }}
              >
                다시 불러오기
              </button>
            )}
            {error.action === 'login' && (
              <button
                type="button"
                className="primary tp-small"
                onClick={onLogin}
              >
                다시 로그인
              </button>
            )}
          </div>
        )}

        {view && (
          <>
            <div className="tp-summary">
              <VerifiedBadge
                badgeItems={items.badgeItems}
                listItems={items.listItems}
                size={30}
              />
              <h2>{view.title}</h2>
            </div>
            {items.listItems.length > 0 ? (
              <ul
                className="tp-items"
                aria-label="확인된 항목"
              >
                {items.listItems.map((label) => (
                  <li key={label}>
                    <span
                      className="tp-check"
                      aria-hidden="true"
                    >
                      <Icon
                        name="check"
                        size={14}
                      />
                    </span>
                    {label}
                  </li>
                ))}
              </ul>
            ) : (
              <p className="tp-muted">아티스트가 실명 본인확인이나 등록부 대조를 마치면 여기에 보여요.</p>
            )}
            {copyrightNotes(state.profile).map((note) => (
              <p
                key={note}
                className="tp-note"
              >
                {note}
              </p>
            ))}
          </>
        )}

        <p className="tp-id">
          아티스트 ID <code>{artistId}</code>
        </p>
      </div>

      {isDemo && (
        <div className="tp-demo">
          <p>체험판에서는 서버에 묻지 않고 예시 아티스트를 보여 줘요.</p>
          <ul>
            {DEMO_ARTISTS.map((artist) => (
              <li key={artist.artistId}>
                <a
                  href={artistTrustPath(artist.artistId)}
                  aria-current={artist.artistId === artistId ? 'page' : undefined}
                  onClick={(event) => openInApp(event, artistTrustPath(artist.artistId))}
                >
                  {artist.name}
                </a>{' '}
                <small>{artist.about}</small>
              </li>
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}
