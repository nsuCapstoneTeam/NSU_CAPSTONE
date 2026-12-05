import { useLayoutEffect, useRef } from 'react';
import './demo-banner.css';

// 시연 환경 배너 (NSU-212, ADR demo_environment/00 §5)
// 로그인 화면을 포함한 모든 화면 맨 위에 늘 띄웁니다. 닫기 버튼과 설정은 두지 않습니다.
// 화면을 바꿀 때마다 화면 낭독기가 다시 읽지 않도록 role="alert"는 쓰지 않습니다.
// 처리방침은 새 탭으로 열어, 가입 중에 눌러도 입력값이 남게 합니다.
// 배너 높이를 --demo-banner-height로 알려, 화면 높이를 꽉 채우는 로그인 화면이 그만큼 줄어들게 합니다 (cd-login.css)
export default function DemoBanner() {
  const ref = useRef(null);
  useLayoutEffect(() => {
    const el = ref.current;
    const root = document.documentElement;
    if (!el) return undefined;
    const apply = () => root.style.setProperty('--demo-banner-height', `${el.offsetHeight}px`);
    apply();
    if (!('ResizeObserver' in window)) return () => root.style.removeProperty('--demo-banner-height');
    const observer = new ResizeObserver(apply);
    observer.observe(el);
    return () => {
      observer.disconnect();
      root.style.removeProperty('--demo-banner-height');
    };
  }, []);

  return (
    <aside
      ref={ref}
      className="demo-banner"
      aria-label="시연 환경 안내"
    >
      <p>
        시연 환경입니다. 이 서버의 본인확인은 테스트 본인확인이라 실제 이름을 확인하지 않습니다. 이 서버의 곡은 AI로 만든
        시연 음원입니다.{' '}
        <a
          href="/privacy"
          target="_blank"
          rel="noopener noreferrer"
        >
          개인정보 처리방침
          <span className="demo-banner-sr"> (새 탭)</span>
        </a>
      </p>
    </aside>
  );
}
