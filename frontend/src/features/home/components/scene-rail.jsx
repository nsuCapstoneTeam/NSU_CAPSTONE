import { RAIL_STEPS, railCount, railLabel, railProgress, railStatus, railVisible } from '../scene-rail.js';
import './scene-rail.css';

// 움직임 줄이기 설정이면 부드럽게 흐르지 않고 바로 이동
function scrollBehavior() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth';
}

// 홈 03 매칭 단계 표시 (NSU-275, Figma '홈 03 단계 표시 시안 (후보 A)')
// 넓은 화면: 왼쪽 여백에 CD 점 5개와 건너뛰기. 좁은 화면(960px 이하): 화면 위에 붙는 띠.
// - 지금 장면은 track-matching.jsx가 이미 아는 장면 번호(scene)를 그대로 받음
// - 구간 전체를 덮는 칸 안의 화면 높이 칸에 붙어(sticky) 있어서, 03 구간을 벗어나면 함께 올라감
// - 점을 누르면 그 장면의 글 블록으로, 건너뛰기를 누르면 04 시작하기로 가고 포커스도 옮김
export default function SceneRail({ scene, stepsRef }) {
  const visible = railVisible(scene);
  const now = RAIL_STEPS.find((s) => s.step === scene);

  // 그 장면 글 블록의 맨 위로 이동. 긴 블록도 제목부터 보이고, 좁은 화면에서는 위쪽 띠 높이만큼 띄움(scroll-margin-top)
  // 넓은 화면은 글 묶음이 화면 가운데에 붙어 있어서 맨 위로 가도 가운데에 보임
  function goTo(step) {
    const target = stepsRef.current?.querySelector(`[data-scene="${step}"]`);
    target?.scrollIntoView({ behavior: scrollBehavior(), block: 'start' });
  }

  function skip() {
    const start = document.getElementById('home-track-start');
    if (!start) return;
    start.scrollIntoView({ behavior: scrollBehavior(), block: 'start' });
    document.getElementById('home-track-start-title')?.focus({ preventScroll: true });
  }

  return (
    <div className="tt-rail-track">
      <div className="tt-rail-anchor">
        <nav
          className="tt-rail"
          data-show={visible ? 'on' : 'off'}
          aria-label="03 매칭 단계"
          style={{ '--rail-progress': railProgress(scene) }}
        >
          <p
            className="tt-rail-now"
            aria-hidden="true"
          >
            <strong>{railCount(scene)}</strong>
            {now?.name}
          </p>
          <ol className="tt-rail-list">
            {RAIL_STEPS.map(({ step, name }) => {
              const status = railStatus(step, scene);
              return (
                <li key={step}>
                  <button
                    type="button"
                    className="tt-rail-dot"
                    data-status={status}
                    aria-label={railLabel(step)}
                    aria-current={status === 'now' ? 'step' : undefined}
                    onClick={() => goTo(step)}
                  >
                    <span
                      className="tt-rail-disc"
                      aria-hidden="true"
                    />
                    <span
                      className="tt-rail-num"
                      aria-hidden="true"
                    >
                      {step}
                    </span>
                    <span
                      className="tt-rail-name"
                      aria-hidden="true"
                    >
                      {name}
                    </span>
                  </button>
                </li>
              );
            })}
          </ol>
          <p
            className="tt-rail-count"
            aria-hidden="true"
          >
            {railCount(scene)}
          </p>
          <button
            type="button"
            className="tt-rail-skip"
            aria-label="시작하기로 건너뛰기"
            onClick={skip}
          >
            <svg
              viewBox="0 0 18 18"
              width="18"
              height="18"
              aria-hidden="true"
            >
              <path d="M3 3l8 6-8 6z" />
              <rect
                x="12.5"
                y="3"
                width="2.5"
                height="12"
                rx="1"
              />
            </svg>
            <span aria-hidden="true">건너뛰기</span>
          </button>
        </nav>
      </div>
    </div>
  );
}
