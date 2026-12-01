import { useEffect, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import { ConditionCard } from '../../matching/components/reason-slider.jsx';
import SongRow from '../../matching/components/song-row.jsx';
import useSongPlayer from '../../matching/use-song-player.js';
import { buildSongResults } from '../../matching/song-results.js';
import '../../matching/song-search.css';
import { MATCHING_SAMPLE as SAMPLE } from '../matching-sample.js';
import {
  MACHINE_HEIGHT,
  MACHINE_WIDTH,
  MACHINE_X,
  MACHINE_Y,
  SCENES,
  STAGE_HEIGHT,
  STAGE_WIDTH,
  armLayer,
  cameraDuration,
  cameraTransform,
  isDimmed,
  isUpright,
  partLift,
} from '../turntable-scenes.js';
import { RankChart, SimilarityChart } from './matching-charts.jsx';
import SimilarityDial from './similarity-dial.jsx';
import TurntableFloor from './turntable-floor.jsx';
import TurntableLayer from './turntable-layer.jsx';
import './track-matching.css';

// 추천 결과 체험 데이터 (매칭 화면과 같은 값). 홈에서는 1~4위만 보여 줌
const RESULTS = buildSongResults(new Date(0));
const SHOWN = RESULTS.items.slice(0, 4);
// 필수 조건 카드와 추천 결과 펼치기에 쓰는 행사 조건 (예시)
const BASIS = {
  tempo: 'FAST',
  event: { title: '가을 캠퍼스 페스티벌', date: '2026-10-15', region: '서울', budget: 50 },
};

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
// - 장면은 글 블록이 화면 가운데 띠에 들어오면 바뀜 (IntersectionObserver, 스크롤 이벤트 없음)
// - 카메라·부품은 transform과 opacity만 움직임 (track-matching.css). 움직임 줄이기면 바로 바뀜
// - 960px 이하: 카메라 없이 글 블록마다 그 부품 그림을 작게 보여 줌
export default function TrackMatching({ sectionProps, navigate }) {
  // 지금 장면과 바로 앞 장면 (카메라 시간을 정할 때 씀)
  const [move, setMove] = useState({ scene: 0, from: 0 });
  const scene = move.scene;
  // 무대(1440×900)를 화면에 맞추는 비율
  const [fit, setFit] = useState(null);
  const viewRef = useRef(null);
  const stepsRef = useRef(null);
  const player = useSongPlayer();
  const [openId, setOpenId] = useState(null);
  const [saved, setSaved] = useState([]);
  const current = SCENES[scene];
  const camera = cameraTransform(current);
  const cameraMs = cameraDuration(SCENES[move.from], current);
  const arm = armLayer(current);

  useEffect(() => {
    const steps = [...(stepsRef.current?.querySelectorAll('[data-scene]') ?? [])];
    if (!('IntersectionObserver' in window) || steps.length === 0) return undefined;
    // 화면 세로 가운데 20% 띠에 들어온 글 블록의 장면을 보여 줌
    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (!entry.isIntersecting) return;
          const next = Number(entry.target.dataset.scene);
          setMove((m) => (m.scene === next ? m : { scene: next, from: m.scene }));
        });
      },
      { rootMargin: '-40% 0px -40% 0px' },
    );
    steps.forEach((step) => observer.observe(step));
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    const view = viewRef.current;
    if (!view || !('ResizeObserver' in window)) return undefined;
    // 무대가 화면을 다 덮도록 (가로·세로 중 큰 비율)
    const observer = new ResizeObserver(([entry]) => {
      const { width, height } = entry.contentRect;
      setFit(Math.max(width / STAGE_WIDTH, height / STAGE_HEIGHT));
    });
    observer.observe(view);
    return () => observer.disconnect();
  }, []);

  function toggleSaved(id) {
    setSaved((list) => (list.includes(id) ? list.filter((v) => v !== id) : [...list, id]));
  }

  return (
    <section
      {...sectionProps}
      className="stage-track stage-track-matching"
      data-scene={current.key}
      aria-labelledby="home-track-matching-title"
    >
      <div
        ref={viewRef}
        className="tt-view"
        aria-hidden="true"
      >
        <div
          className="tt-stage"
          style={{ '--tt-fit': fit ?? 1 }}
        >
          <div
            className="tt-camera"
            style={{
              '--cam-x': `${camera.x}px`,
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
                />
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
          <h2
            id="home-track-matching-title"
            className="tt-title"
          >
            음악 유사도 매칭
          </h2>
          <p className="tt-lead">
            고른 음악 조건과 소리가 가장 비슷한 곡부터 추천해요. 가운데 CD부터 부품을 하나씩 열어 봐요.
          </p>
        </article>

        <article
          className="tt-step is-dial"
          data-scene="1"
        >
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
        </article>

        <article
          className="tt-step"
          data-scene="2"
        >
          <TurntableLayer
            part="platter"
            on
            still
          />
          <h3 className="tt-step-title">고른 음악 조건</h3>
          <p className="tt-value">조건 {SAMPLE.conditions.length}가지가 영어 문구 한 줄로</p>
          <div className="tt-why">
            <h4>무엇과 비교해요?</h4>
            <dl className="tt-conditions">
              {SAMPLE.conditions.map(([label, value]) => (
                <div key={label}>
                  <dt>{label}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
            <p
              className="tt-keyphrase"
              lang="en"
            >
              {SAMPLE.keyphrase}
            </p>
            <p className="tt-caption">
              행사 관계자가 고른 조건을 정해 둔 영어 낱말로 바꿔 한 문장으로 이어요. 고르지 않은 조건은 문장에서 빠지고, 행사
              설명 글은 넣지 않아요.
            </p>
            <p className="tt-note">문구는 예시이며, 낱말은 AI 검증 결과에 따라 바뀔 수 있어요.</p>
          </div>
        </article>

        <article
          className="tt-step"
          data-scene="3"
        >
          <TurntableLayer
            part="arm"
            on
            still
          />
          <h3 className="tt-step-title">순위</h3>
          <p className="tt-value">음악 유사도가 높은 순서로 최대 100곡</p>
          <div className="tt-why">
            <h4>순서는 어떻게 정해요?</h4>
            <RankChart />
            <p className="tt-caption">
              후보 곡마다 같은 방법으로 음악 유사도를 구하고, 높은 곡부터 1위로 줄 세워요. 순서를 정하는 데는 음악 유사도만
              써요. 후보는 다음 부품의 필수 조건으로 미리 걸러져요.
            </p>
          </div>
        </article>

        <article
          className="tt-step"
          data-scene="4"
        >
          <TurntableLayer
            part="plate"
            on
            still
          />
          <h3 className="tt-step-title">필수 조건</h3>
          <p className="tt-value">5개 모두 통과한 곡만 후보</p>
          <div className="tt-why">
            <h4>왜 이 곡이 목록에 있어요?</h4>
            <ConditionCard
              item={SHOWN[0]}
              basis={BASIS}
            />
            <p className="tt-caption">
              음악 유사도를 구하기 전에, 아티스트 인증, 저작권, 일정, 지역, 예산 5가지를 모두 통과한 곡만 후보로 남겨요. 순위는
              이 후보들끼리만 매겨요.
            </p>
          </div>
        </article>

        <article
          className="tt-step"
          data-scene="5"
        >
          <h3 className="tt-step-title">추천 결과</h3>
          <p className="tt-value">음악 유사도 순서대로 상위 10곡</p>
          <div className="tt-why">
            <h4>왜 이 순서예요?</h4>
            <ol
              className="song-list tt-songs"
              aria-label="추천 곡 예시"
            >
              {SHOWN.map((item) => (
                <SongRow
                  key={item.music.id}
                  item={item}
                  expanded={openId === item.music.id}
                  onToggle={() => setOpenId(openId === item.music.id ? null : item.music.id)}
                  player={player}
                  basis={BASIS}
                  saved={saved.includes(item.artist.id)}
                  onSave={() => toggleSaved(item.artist.id)}
                />
              ))}
            </ol>
            <p className="tt-caption">
              음악 유사도가 높은 순서대로 상위 10곡을 먼저 보여 줘요. 더보기를 누르면 최대 100곡까지 볼 수 있어요.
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
        </article>
      </div>
    </section>
  );
}
