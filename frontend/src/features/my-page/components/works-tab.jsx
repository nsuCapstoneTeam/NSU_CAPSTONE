import VideoLinks from './video-links.jsx';
import ExternalAccountsPanel from '../../external-accounts/external-accounts-panel.jsx';
import { useRef } from 'react';
import AiRecommendationPanel from '../../ai-recommendation/ai-recommendation-panel.jsx';
import { useAiRecommendation } from '../../ai-recommendation/use-ai-recommendation.js';
import { AUTH_API_MODE } from '../../auth/api/auth-api.js';
import MusicUploadPanel from '../../music-upload/music-upload-panel.jsx';

// 마이페이지 '작업물' 메뉴 (아티스트): AI 추천, 공연 영상 링크, 외부 계정, 곡 올리기
// (섭외 요청 우편함은 '섭외 요청' 메뉴로 분리, NSU-110)
// 곡 올리기(NSU-200)가 예전 '작업물 미리 듣기'를 대신한다. 고른 파일은 올리기 전에 미리 들을 수 있다
// AI 추천 상태는 이 메뉴가 한 번 읽어 AI 추천 칸과 곡 올리기 칸이 같이 쓴다 (NSU-268: 꺼져 있으면 곡은 '분석 대기')
export default function WorksTab({ active, profile, setProfile, notify }) {
  const ai = useAiRecommendation(profile.userId);
  const aiTitleRef = useRef(null);
  // [AI 추천 켜러 가기]: 맨 위 AI 추천 칸 제목으로 옮기고 포커스 (움직임 줄이기 설정이면 바로 이동)
  function goToAi() {
    const title = aiTitleRef.current;
    if (!title) return;
    const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    title.scrollIntoView?.({ block: 'start', behavior: reduce ? 'auto' : 'smooth' });
    title.focus({ preventScroll: true });
  }
  return (
    <div className="works-stack">
      <AiRecommendationPanel
        state={ai}
        titleRef={aiTitleRef}
      />
      <VideoLinks
        active={active}
        profile={profile}
        setProfile={setProfile}
        notify={notify}
      />
      <ExternalAccountsPanel />
      <div className="works-grid">
        <MusicUploadPanel
          isDemo={AUTH_API_MODE !== 'server'}
          active={active}
          aiTurnedOn={ai.status ? ai.status.isTurnedOn === true : null}
          onGoToAi={goToAi}
        />
      </div>
    </div>
  );
}
