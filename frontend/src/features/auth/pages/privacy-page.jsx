import TermBody from '../components/term-body.jsx';
import { PRIVACY_EFFECTIVE_DATE, privacySections } from '../signup-terms.js';
import './privacy-page.css';

// 개인정보 처리방침 화면 (/privacy, NSU-212, ADR demo_environment/00 §2·부록 B)
// 로그인 없이 열리고, 시연 배너와 가입 화면의 링크가 새 탭으로 엽니다.
// 문구는 signup-terms.js 한 곳에 있고, 가입 약관(privacy·overseas-transfer)의 표를 그대로 다시 씁니다.
// 법률 검토 전 시연용 초안이며, <…> 자리표시자는 서버를 외부에 열기 전에 채웁니다.
const SECTIONS = privacySections();

export default function PrivacyPage() {
  return (
    <section
      className="privacy-page"
      aria-labelledby="privacy-title"
    >
      <h1 id="privacy-title">개인정보 처리방침</h1>
      <p className="privacy-meta">시행일: {PRIVACY_EFFECTIVE_DATE}</p>
      <p className="privacy-lead">CLAP SOUND 졸업 작품 시연 서버는 개인정보를 다음과 같이 처리합니다.</p>
      <ol className="privacy-sections">
        {SECTIONS.map(({ title, body }) => (
          <li key={title}>
            <h2>{title}</h2>
            <TermBody
              body={body}
              className="privacy-body"
            />
          </li>
        ))}
      </ol>
    </section>
  );
}
