import { useEffect, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import RecommendationList from '../../matching/components/recommendation-list.jsx';
import { conditionNames } from '../../matching/recommendation-card.js';
import { MATCHING_SAMPLE as SAMPLE, SAMPLE_PASSED, SAMPLE_PICKS, sampleRecommendations, sampleSelection } from '../matching-sample.js';
import {
  MACHINE_HEIGHT,
  MACHINE_WIDTH,
  MACHINE_X,
  MACHINE_Y,
  SCENES,
  STAGE_HEIGHT,
  STAGE_WIDTH,
  armLayer,
  boardFold,
  boardPlace,
  cameraDuration,
  cameraTransform,
  isDimmed,
  isUpright,
  partLift,
  stageCropX,
} from '../turntable-scenes.js';
import { RING_COUNT, ringPlace } from '../result-ring.js';
import { SCENE_LINE, pickScene } from '../scene-pick.js';
import useConditionHologram from '../use-condition-hologram.js';
import useResultRing from '../use-result-ring.js';
import ConditionBoard from './condition-board.jsx';
import ConditionHologram from './condition-hologram.jsx';
import { RankChart, SimilarityChart } from './matching-charts.jsx';
import RankArm from './rank-arm.jsx';
import ResultRing, { RecordTint } from './result-ring.jsx';
import SceneRail from './scene-rail.jsx';
import SimilarityDial from './similarity-dial.jsx';
import TurntableFloor from './turntable-floor.jsx';
import TurntableLayer from './turntable-layer.jsx';
import './track-matching.css';

// 추천 결과 예시 카드 (매칭 화면과 같은 카드). 목록(좁은 화면, 움직임 줄이기)은 1~4위만 보여 줌
const SHOWN = sampleRecommendations(4);
// 넓은 화면에서 턴테이블 둘레를 도는 곡 (1~6위, 앞 곡은 카드이고 나머지는 CD, NSU-272)
const RING = sampleRecommendations(RING_COUNT);
const RESULTS_SCENE = SCENES.find((s) => s.key === 'results');
// 필수 조건 장면에서 보여 줄 조건 이름
const PASSED = conditionNames(SAMPLE_PASSED);
// 조건판이 다 고른 뒤의 완성 문장 (넓은 화면에서는 무대 조건판이 화면 읽기에서 숨어 있어 글 블록에 따로 둠)
const SAMPLE_SENTENCE = sampleSelection(SAMPLE_PICKS.length).sentence;

// 턴테이블 그림을 쌓는 순서 (아래부터). 톤암은 띄운 부품 사이에 그려야 해서 세 자리에 두고 하나만 보여 줌
const STACK = [
  { part: 'base' },
  { part: 'plate' },
  { part: 'arm', slot: 'low' },
  { part: 'platter' },
  { part: 'arm', slot: 'mid' },
  { part: 'record' },
  { part: 'arm', slot: 'top' },
];

// 셋째 구간: 음악 매칭 (NSU-188)
// 순위에 쓰는 정보(음악 유사도, 고른 음악 조건, 순위, 필수 조건)를 턴테이블 부품 하나씩에 맡겨, 위 부품부터 하나씩 띄워 열어 봅니다.
// 아래로 내릴 때마다 카메라가 그 부품으로 다가가고 왼쪽에 설명과 '왜?' 상자가 나옵니다.
// 음악 유사도 장면만 상자 없이, 선 CD를 무대 배경처럼 키우고 그 위에 계기판 그림을 겹칩니다 (similarity-dial.jsx).
// 순위에 쓰지 않는 정보(템포, 리듬 등)는 보여 주지 않습니다.
// - 장면은 글 블록 윗변이 화면 60% 선을 넘으면 바뀜 (IntersectionObserver, 스크롤 이벤트 없음, NSU-275)
// - 넓은 화면에서 글은 자기 블록 안에서 화면 가운데에 붙어 있다가 다음 글이 올라오면 밀려 올라감 (.tt-step-body)
// - 카메라·부품은 transform과 opacity만 움직임 (track-matching.css). 움직임 줄이기면 바로 바뀜
// - 960px 이하: 카메라 없이 글 블록마다 그 부품 그림을 작게 보여 줌
export default function TrackMatching({ sectionProps, navigate }) {
  // 지금 장면과 바로 앞 장면 (카메라 시간을 정할 때 씀)
  const [move, setMove] = useState({ scene: 0, from: 0 });
  const scene = move.scene;
  // 무대(1440×900)를 화면에 맞추는 비율
  const [fit, setFit] = useState(null);
  // 화면 크기 (무대 조건판의 자리와 배율을 정할 때 씀)
  const [viewSize, setViewSize] = useState(null);
  const viewRef = useRef(null);
  const stepsRef = useRef(null);
  const current = SCENES[scene];
  const camera = cameraTransform(current);
  const cameraMs = cameraDuration(SCENES[move.from], current);
  const arm = armLayer(current);
  // 순위 장면은 Figma처럼 그래프가 글 블록 오른쪽에 오도록, 화면이 좁아 무대 양옆이 잘리면 잘린 만큼 무대 그림을 오른쪽으로 옮김
  const rankShift = current.key === 'ranking' ? stageCropX(fit, viewSize) : 0;
  // 필수 조건 장면: 무대 홀로그램과 글 블록 칩이 같은 순서로 켜짐 (NSU-271)
  // 카메라가 다 다가간 뒤에 켬. 음악 유사도 장면에서 바로 오면 카메라가 2.6초 움직이므로 그만큼 기다림
  const conditions = current.key === 'conditions';
  const holo = useConditionHologram(conditions, PASSED.length, cameraMs);
  // 추천 결과 장면: 상위 곡이 장르 색 CD로 턴테이블 둘레를 돌고 앞 곡은 카드로 열림. 카메라가 다가간 뒤부터 셈 (NSU-272)
  const ring = useResultRing({
    active: current.key === 'results',
    items: RING,
    place: ringPlace(viewSize, fit, cameraTransform(RESULTS_SCENE)),
    startMs: cameraMs,
  });

  useEffect(() => {
    const bodies = [...(stepsRef.current?.querySelectorAll('.tt-step-body') ?? [])];
    if (!('IntersectionObserver' in window) || bodies.length === 0) return undefined;
    // 글 블록 윗변이 화면 60% 선을 넘은 마지막 장면을 보여 줌 (scene-pick.js, NSU-275)
    // 글이 선을 넘거나 화면 위로 나갈 때마다 모든 글 블록 위치를 다시 재서 고르므로, 빠르게 내려도 지금 위치에 맞음
    function update() {
      const next = pickScene(
        bodies.map((body) => body.getBoundingClientRect().top),
        window.innerHeight * SCENE_LINE,
      );
      setMove((m) => (m.scene === next ? m : { scene: next, from: m.scene }));
    }
    // 관찰 칸의 아래 경계를 기준선과 같은 px로 둠. % 여백은 브라우저에 따라 화면 너비 기준으로 계산될 수 있어서
    // 화면 높이로 직접 계산하고, 화면 크기가 바뀌면 다시 만듦
    let observer = null;
    function observe() {
      observer?.disconnect();
      observer = new IntersectionObserver(update, {
        rootMargin: `0px 0px -${Math.round(window.innerHeight * (1 - SCENE_LINE))}px 0px`,
        threshold: [0, 1],
      });
      bodies.forEach((body) => observer.observe(body));
      update();
    }
    observe();
    window.addEventListener('resize', observe);
    return () => {
      window.removeEventListener('resize', observe);
      observer?.disconnect();
    };
  }, []);

  useEffect(() => {
    const view = viewRef.current;
    if (!view || !('ResizeObserver' in window)) return undefined;
    // 무대가 화면을 다 덮도록 (가로·세로 중 큰 비율)
    const observer = new ResizeObserver(([entry]) => {
      const { width, height } = entry.contentRect;
      setFit(Math.max(width / STAGE_WIDTH, height / STAGE_HEIGHT));
      setViewSize({ width, height });
    });
    observer.observe(view);
    return () => observer.disconnect();
  }, []);

  return (
    <section
      {...sectionProps}
      className="stage-track stage-track-matching"
      data-scene={current.key}
      data-from={SCENES[move.from].key}
      data-ring={ring.ready ? 'ready' : undefined}
      aria-labelledby="home-track-matching-title"
    >
      {/* 지금 몇 번째 장면인지와 건너뛰기 (scene-rail.jsx, NSU-275). 흐름 밖에 있어 무대·글 블록 자리는 그대로 */}
      <SceneRail
        scene={scene}
        stepsRef={stepsRef}
      />
      <div
        ref={viewRef}
        className="tt-view"
      >
        <div
          className="tt-stage"
          aria-hidden="true"
          style={{ '--tt-fit': fit ?? 1 }}
        >
          <div
            className="tt-camera"
            style={{
              '--cam-x': `${camera.x + rankShift}px`,
              '--cam-y': `${camera.y}px`,
              '--cam-z': camera.zoom,
              '--cam-ms': `${cameraMs}ms`,
            }}
          >
            <div
              className="tt-machine"
              style={{
                left: MACHINE_X,
                top: MACHINE_Y,
                width: MACHINE_WIDTH,
                height: MACHINE_HEIGHT,
              }}
            >
              <TurntableFloor />
              {STACK.map(({ part, slot }) => (
                <TurntableLayer
                  key={slot ? `${part}-${slot}` : part}
                  part={part}
                  lift={partLift(current, part)}
                  on={current.on.includes(part)}
                  dim={isDimmed(current, part)}
                  hidden={Boolean(slot) && slot !== arm}
                  upright={isUpright(current, part)}
                  dark={(part === 'plate' || part === 'base') && conditions}
                  tint={part === 'record' && <RecordTint ring={ring} />}
                >
                  {part === 'plate' && (
                    <ConditionHologram
                      frame={holo}
                      codes={SAMPLE_PASSED}
                      names={PASSED}
                    />
                  )}
                </TurntableLayer>
              ))}
            </div>
          </div>
          {SCENES.map((s, i) =>
            s.tags.map(([text, x, y]) => (
              <span
                key={`${s.key}-${text}`}
                className={`tt-tag${i === scene ? ' is-on' : ''}`}
                style={{ left: x, top: y }}
              >
                {text}
              </span>
            )),
          )}
          <SimilarityDial active={current.key === 'similarity'} />
          <RankArm
            active={current.key === 'ranking'}
            shift={rankShift}
          />
        </div>
        {/* 추천 결과: 턴테이블 둘레를 도는 장르 색 CD와 앞자리 둥근 틀 카드 */}
        <ResultRing
          ring={ring}
          onOpenMatching={() => navigate('match')}
        />
        {/* 고른 음악 조건: 플래터가 펴져 된 조건판. 무대(1440×900)의 초점 자리(1010, 450)에 맞춰 놓되 글자는 키우거나 줄이지 않음 */}
        <div
          className="tt-board-stage"
          aria-hidden="true"
          style={{ ...boardPlace(viewSize), ...boardFold(current, viewSize, fit, boardPlace(viewSize), rankShift) }}
        >
          <ConditionBoard
            active={current.key === 'music'}
            startMs={1400}
          />
        </div>
      </div>

      <div
        ref={stepsRef}
        className="tt-steps"
      >
        <article
          className="tt-step is-intro"
          data-scene="0"
        >
          <div className="tt-step-body">
            <h2
              id="home-track-matching-title"
              className="tt-title"
            >
              음악 유사도 매칭
            </h2>
            <p className="tt-lead">
              고른 음악 조건과 소리가 가장 비슷한 곡부터 추천해요. 가운데 CD부터 부품을 하나씩 열어 봐요.
            </p>
          </div>
        </article>

        <article
          className="tt-step is-dial"
          data-scene="1"
        >
          <div className="tt-step-body">
            <TurntableLayer
              part="record"
              on
              still
            />
            <h3 className="tt-step-title">음악 유사도</h3>
            <p className="tt-value">샘플 1위 곡 {SAMPLE.similarity}점</p>
            <p className="tt-dial-text">
              고른 키워드로 만든 문구와 곡의 1분 하이라이트를 CLAP이 같은 공간에 놓아요. 두 화살표 사이 각도(θ)가 작을수록
              음악 유사도가 높아요.
            </p>
            <p className="tt-dial-note">그림은 아주 긴 숫자 묶음의 방향을 평면에 줄여 그린 예시예요.</p>
            {/* 좁은 화면: 무대 계기판 대신 상자 안 그림 */}
            <div className="tt-why is-narrow">
              <h4>왜 {SAMPLE.similarity}점이에요?</h4>
              <SimilarityChart active={current.key === 'similarity'} />
            </div>
          </div>
        </article>

        <article
          className="tt-step"
          data-scene="2"
        >
          <div className="tt-step-body">
            <TurntableLayer
              part="platter"
              on
              still
            />
            <h3 className="tt-step-title">고른 음악 조건</h3>
            <p className="tt-value">고른 조건을 한국어 한 문장으로</p>
            <p className="tt-lead tt-music-lead">
              플래터가 펴지며 음악 조건 판이 돼요. 조건을 고르면 음표가 되어 아래 오선에 모이고, 다 고르면 함께 돌며
              모여 한 문장이 돼요.
            </p>
            <p className="tt-caption is-green">고르지 않은 조건은 문장에서 빠지고, 행사 설명 글은 넣지 않아요.</p>
            <p className="tt-caption is-muted">음악 유사도에는 이 조건을 정해 둔 영어 문구로 바꿔 넣어요.</p>
            {/* 넓은 화면: 화면 읽기용 완성 문장(눈에는 무대 조건판이 보여 줌). 좁은 화면은 아래 조건판의 문장을 읽으므로 숨김 */}
            <p className="tt-sr-sentence">예시 조건판의 완성 문장: {SAMPLE_SENTENCE}</p>
            {/* 좁은 화면: 무대 조건판 대신 글 블록 안에서 */}
            <div className="tt-why is-narrow">
              <ConditionBoard active={current.key === 'music'} />
            </div>
          </div>
        </article>

        <article
          className="tt-step is-rank"
          data-scene="3"
        >
          <div className="tt-step-body">
            <TurntableLayer
              part="arm"
              on
              still
            />
            <h3 className="tt-step-title">순위</h3>
            <p className="tt-value">음악 유사도가 높은 순서로 최대 100곡</p>
            {/* 넓은 화면: 무대에서 톤암이 순위 그래프를 그림 (rank-arm.jsx). 그림 내용은 이 글과 RankChart 설명에 있음 */}
            <p className="tt-dial-text">톤암이 후보 곡의 음악 유사도를 하나씩 재며 순위 그래프를 그려요.</p>
            <p className="tt-dial-note">순서를 정하는 데는 음악 유사도만 써요.</p>
            <p className="tt-caption is-muted">후보는 다음 부품의 필수 조건으로 미리 걸러져요. (예시 데이터)</p>
            {/* 좁은 화면: 무대 그래프 대신 상자 안 그림 */}
            <div className="tt-why is-narrow">
              <h4>순서는 어떻게 정해요?</h4>
              <RankChart />
              <p className="tt-caption">
                후보 곡마다 같은 방법으로 음악 유사도를 구하고, 높은 곡부터 1위로 줄 세워요. 순서를 정하는 데는 음악 유사도만
                써요. 후보는 다음 부품의 필수 조건으로 미리 걸러져요.
              </p>
            </div>
          </div>
        </article>

        <article
          className="tt-step"
          data-scene="4"
        >
          <div className="tt-step-body">
            <TurntableLayer
              part="plate"
              on
              still
              dark
              className="has-holo"
            >
              <ConditionHologram
                frame={holo}
                codes={SAMPLE_PASSED}
                names={PASSED}
              />
            </TurntableLayer>
            <h3 className="tt-step-title">필수 조건</h3>
            <p className="tt-value">{PASSED.length}가지를 모두 통과한 곡만 후보</p>
            <div className="tt-why">
              <h4>왜 이 곡이 목록에 있어요?</h4>
              <ul
                className={`tt-checks${holo.done ? ' is-done' : ''}`}
                aria-label="1위 곡이 통과한 필수 조건"
              >
                {PASSED.map((name, i) => (
                  <li
                    key={name}
                    className={i < holo.lit ? 'is-lit' : undefined}
                  >
                    {name}
                  </li>
                ))}
              </ul>
              <p className="tt-caption">
                음악 유사도를 구하기 전에 이 조건을 모두 통과한 곡만 후보로 남겨요. 행사가 공연 형태를 정했다면 공연 형태도 봐요.
                순위는 이 후보들끼리만 매겨요.
              </p>
            </div>
          </div>
        </article>

        <article
          className="tt-step"
          data-scene="5"
        >
          <div className="tt-step-body">
            <h3 className="tt-step-title">추천 결과</h3>
            {/* 넓은 화면: 상위 곡이 무대의 고리에서 돎 (화면 읽기는 고리의 CD 버튼과 앞 카드로 읽음). 좁은 화면, 움직임 줄이기: 목록 */}
            <p className="tt-value">필수 조건을 통과한 곡 중 소리가 가장 비슷한 곡부터</p>
            <div className="tt-why">
              <p className="tt-caption tt-ring-note">
                턴테이블을 도는 CD는 그중 상위 {RING_COUNT}곡이에요. 앞에 열린 곡의 장르 색이 가운데 CD에 번지고, CD를
                누르면 그 곡으로 바로 넘어가요.
              </p>
              <h4 className="tt-list-note">왜 이 순서예요?</h4>
              <div className="tt-songs tt-list-note">
                <RecommendationList items={SHOWN} />
              </div>
              <p className="tt-caption">
                지금 보이는 결과는 예시라서 매칭 화면의 결과와 다를 수 있어요.
              </p>
              <button
                type="button"
                className="stage-button is-primary"
                onClick={() => navigate('match')}
              >
                조건 매칭 체험하기
                <Icon
                  name="arrow"
                  size={16}
                />
              </button>
            </div>
          </div>
        </article>
      </div>
    </section>
  );
}
