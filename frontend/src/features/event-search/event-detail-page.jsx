import { useEffect, useState } from 'react';
import PageLoading from '../../components/common/page-loading.jsx';
import EventComments from '../event-comments/components/event-comments.jsx';
import ApplyPanel from '../offers/components/apply-panel.jsx';
import { EventsApiError, eventsApi } from '../events/events-api.js';
import EventDetail from './components/event-detail.jsx';
import { detailErrorOf } from './event-detail-rules.js';
import { DEMO_PUBLIC_EVENTS } from './event-search-data.js';
import './event-search.css';

// 주소로 연 행사 상세 (NSU-197, 행사 API docs/api/03_events.md §1 상세·§4 열람 권한)
// 서버 모드는 GET /api/v1/events/{eventId}. 볼 수 있는지는 서버가 판정하고 화면은 따로 거르지 않는다.
// 체험 모드는 이 브라우저에 저장한 내 행사와 행사 찾기의 예시 행사에서 찾는다.
//   onLogin: 로그인 시간이 지났을 때 로그인 화면으로 (로그인하면 이 행사로 돌아옴)
//   onBack: 행사 찾기로
//   notify: 화면 위 알림
//   role: 로그인한 역할 'artist' | 'organizer' (댓글에 보일 내 이름을 읽을 프로필)
//   onMyPage(tab): 마이페이지 탭으로 (지원하기 칸의 본인확인·프로필·섭외 요청 안내, NSU-265)
//   myProfile: 체험 모드의 내 프로필 { name, organization }, userId: 체험 모드의 내 계정 (댓글 작성자와 내 댓글 판정)
async function loadEvent(api, eventId) {
  try {
    return await api.get(eventId);
  } catch (error) {
    if (api.mode === 'server' || error.code !== 'EVENT_NOT_FOUND') throw error;
    const sample = DEMO_PUBLIC_EVENTS.find((event) => event.id === eventId);
    if (!sample) throw error;
    return sample;
  }
}

export default function EventDetailPage({ eventId, onLogin, onBack, onMyPage, notify, role, myProfile, userId, api = eventsApi }) {
  // { status: 'loading' | 'ready' | 'error', event, error }
  const [state, setState] = useState({ status: 'loading', event: null, error: null });
  // 다시 불러오기를 누를 때마다 올려 효과를 다시 돌린다
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    loadEvent(api, eventId).then(
      (event) => {
        if (!cancelled) setState({ status: 'ready', event, error: null });
      },
      (error) => {
        if (cancelled) return;
        const code = error instanceof EventsApiError ? error.code : 'UNKNOWN_ERROR';
        setState({ status: 'error', event: null, error: detailErrorOf(code) });
      },
    );
    return () => {
      cancelled = true;
    };
  }, [api, eventId, attempt]);

  if (state.status === 'loading') return <PageLoading />;

  if (state.status === 'error') {
    const { title, body, action } = state.error;
    return (
      <section
        className="es-detail es-detail-error"
        aria-labelledby="es-detail-error-title"
      >
        <div className="panel">
          <h1
            id="es-detail-error-title"
            tabIndex={-1}
          >
            {title}
          </h1>
          {body && <p>{body}</p>}
          <div className="button-row">
            {action === 'login' && (
              <button
                type="button"
                className="primary"
                onClick={onLogin}
              >
                다시 로그인
              </button>
            )}
            {action === 'retry' && (
              <button
                type="button"
                className="primary"
                onClick={() => {
                  setState({ status: 'loading', event: null, error: null });
                  setAttempt((n) => n + 1);
                }}
              >
                다시 불러오기
              </button>
            )}
            <button
              type="button"
              className="secondary"
              onClick={onBack}
            >
              행사 찾기로 가기
            </button>
          </div>
        </div>
      </section>
    );
  }

  return (
    <EventDetail
      event={state.event}
      onBack={onBack}
      backLabel="행사 찾기로 가기"
      showStagePlan={api.mode !== 'server'}
      applySlot={
        <ApplyPanel
          event={state.event}
          role={role}
          onMyPage={onMyPage}
          onLogin={onLogin}
          notify={notify}
        />
      }
    >
      {/* 공개 행사 댓글 (NSU-192): 비공개 행사에는 댓글 칸이 없다 (댓글 계약 §2) */}
      {state.event.visibility === 'PUBLIC' && (
        <EventComments
          eventId={state.event.id}
          role={role === 'organizer' ? 'EVENT_PARTNER' : 'ARTIST'}
          demoProfile={myProfile}
          demoUserId={userId}
          onLogin={onLogin}
        />
      )}
    </EventDetail>
  );
}
