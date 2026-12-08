import VideoLinks from './video-links.jsx';
import ExternalAccountsPanel from '../../external-accounts/external-accounts-panel.jsx';
import AiRecommendationPanel from '../../ai-recommendation/ai-recommendation-panel.jsx';
import { AUTH_API_MODE } from '../../auth/api/auth-api.js';
import MusicUploadPanel from '../../music-upload/music-upload-panel.jsx';

// 마이페이지 '작업물' 메뉴 (아티스트): AI 추천, 공연 영상 링크, 외부 계정, 곡 올리기
// (섭외 요청 우편함은 '섭외 요청' 메뉴로 분리, NSU-110)
// 곡 올리기(NSU-200)가 예전 '작업물 미리 듣기'를 대신한다. 고른 파일은 올리기 전에 미리 들을 수 있다
export default function WorksTab({ active, profile, setProfile, notify }) {
  return (
    <div className="works-stack">
      <AiRecommendationPanel userId={profile.userId} />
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
        />
      </div>
    </div>
  );
}
