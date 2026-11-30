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
  cameraTransform,
  isDimmed,
  isUpright,
  partLift,
} from '../turntable-scenes.js';
import { barMs } from '../matching-charts.js';
import { RhythmChart, SimilarityChart, TempoChart } from './matching-charts.jsx';
import TurntableFloor from './turntable-floor.jsx';
import TurntableLayer from './turntable-layer.jsx';
import './track-matching.css';

// 추천 결과 체험 데이터 (매칭 화면과 같은 값). 홈에서는 1~4위만 보여 줌
// 리듬 장면의 숫자 (예시 곡)
const BEAT_COUNT = SAMPLE.beats.filter(Boolean).length;
const BAR_SECONDS = (barMs(SAMPLE.bpm) / 1000).toFixed(1);

const RESULTS = buildSongResults(new Date(0));
const SHOWN = RESULTS.items.slice(0, 4);
// 필수 조건 둘째 줄과 템포 비교에 쓰는 행사 조건 (예시)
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

// 셋째 구간: 음악 매칭 (NSU-188, Figma '홈 로드맵 + 03 스크롤' 03 장면 0~5)
// 오른쪽 턴테이블을 부품별로 나눠, 아래로 내릴 때마다 카메라가 부품 하나로 다가가고
// 왼쪽 글 블록에 그 부품이 뜻하는 항목과 '왜?' 상자가 나옵니다.
// - 장면은 글 블록이 화면 가운데 띠에 들어오면 바뀜 (IntersectionObserver, 스크롤 이벤트 없음)
// - 카메라·부품은 transform과 opacity만 움직임 (track-matching.css). 움직임 줄이기면 바로 바뀜
// - 960px 이하: 카메라 없이 글 블록마다 그 부품 그림을 작게 보여 줌
export default function TrackMatching({ sectionProps, navigate }) {
  const [scene, setScene] = useState(0);
  // 무대(1440×900)를 화면에 맞추는 비율
  const [fit, setFit] = useState(null);
  const viewRef = useRef(null);
  const stepsRef = useRef(null);
  const player = useSongPlayer();
  const [openId, setOpenId] = useState(null);
  const [saved, setSaved] = useState([]);
  const current = SCENES[scene];
  const camera = cameraTransform(current);
  const arm = armLayer(current);

  useEffect(() => {
    const steps = [...(stepsRef.current?.querySelectorAll('[data-scene]') ?? [])];
    if (!('IntersectionObserver' in window) || steps.length === 0) return undefined;
    // 화면 세로 가운데 20% 띠에 들어온 글 블록의 장면을 보여 줌
    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) setScene(Number(entry.target.dataset.scene));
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
            style={{ '--cam-x': `${camera.x}px`, '--cam-y': `${camera.y}px`, '--cam-z': camera.zoom }}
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
                  unroll={current.key === 'rhythm' && part === 'platter'}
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
            CLAP은 음악 유사도로 곡을 골라요. 나머지 부품은 그 곡이 왜 어울리는지 보여 주는 설명이에요.
          </p>
        </article>

        <article
          className="tt-step"
          data-scene="1"
        >
          <TurntableLayer
            part="record"
            on
            still
          />
          <h3 className="tt-step-title">음악 유사도</h3>
          <p className="tt-value">샘플 1위 곡 {SAMPLE.similarity}점</p>
          <div className="tt-why">
            <h4>왜 {SAMPLE.similarity}점이에요?</h4>
            <SimilarityChart />
            <p className="tt-caption">
              고른 조건으로 만든 영어 문구와 곡의 1분 하이라이트를 CLAP이 각각 숫자 묶음으로 바꿔요. 두 묶음이 가리키는 방향이
              가까울수록(θ가 작을수록) 음악 유사도가 높아요. 1위 곡이 조건과 가장 가까워서 {SAMPLE.similarity}점이에요.
            </p>
            <p className="tt-note">그림은 아주 긴 숫자 묶음의 방향을 평면에 줄여 그린 예시예요.</p>
          </div>
        </article>

        <article
          className="tt-step is-rhythm"
          data-scene="2"
        >
          <TurntableLayer
            part="platter"
            on
            still
          />
          <h3 className="tt-step-title">리듬</h3>
          <p className="tt-value">한 마디에 박 {SAMPLE.beats.filter(Boolean).length}번</p>
          <div className="tt-why">
            <h4>왜 박 {BEAT_COUNT}번이에요?</h4>
            <dl className="tt-facts">
              <div>
                <dt>박 {BEAT_COUNT}번</dt>
                <dd>한 마디 16칸 중</dd>
              </div>
              <div>
                <dt>BPM {SAMPLE.bpm}</dt>
                <dd>한 마디 약 {BAR_SECONDS}초</dd>
              </div>
            </dl>
            {/* 넓은 화면은 오른쪽 플래터가 이 그래프로 펼쳐지므로 좁은 화면에서만 보여 줌 */}
            <div className="tt-narrow-only">
              <RhythmChart active={scene === 2} />
            </div>
            <p className="tt-caption">한 마디를 16칸으로 나눠, 박이 어느 칸에 나오는지 그렸어요.</p>
            <ul className="tt-legend">
              <li>물결 꼭대기(1, 5, 9, 13칸)는 4칸마다 오는 기본 박이에요.</li>
              <li>동그라미는 이 곡에서 박이 나오는 칸이에요. 큰 동그라미는 기본 박 자리에 나오는 박이에요.</li>
              <li>공은 BPM {SAMPLE.bpm} 빠르기로 한 마디를 지나가며 박을 짚어요.</li>
            </ul>
            <p className="tt-note">리듬은 순위에 쓰지 않는 참고 정보이고, 그림의 박은 예시예요.</p>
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
          <h3 className="tt-step-title">템포</h3>
          <p className="tt-value">
            BPM {SAMPLE.bpm}, 고른 템포 {SAMPLE.wantedTempo.from}~{SAMPLE.wantedTempo.to}
          </p>
          <div className="tt-why">
            <h4>템포는 순위에 영향을 주나요?</h4>
            <TempoChart />
            <p className="tt-caption">파란 선(음악 유사도)은 순위대로 내려가지만, 분홍 선(BPM)은 위아래로 오가요.</p>
            <p className="tt-note">템포는 점수에 들어가지 않아서 순서가 바뀌지 않아요.</p>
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
          <p className="tt-value">5개 모두 통과</p>
          <div className="tt-why">
            <h4>왜 이 곡이 목록에 있어요?</h4>
            <ConditionCard
              item={SHOWN[0]}
              basis={BASIS}
            />
            <p className="tt-caption">
              아티스트 인증, 저작권, 일정, 지역, 예산 5가지를 모두 통과한 곡만 목록에 올라요. 하나라도 통과하지 못하면 목록에
              나오지 않아요.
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
              음악 유사도가 높은 순서대로 상위 10곡을 먼저 보여 줘요. 더보기를 누르면 최대 100곡까지 볼 수 있어요. 템포와 리듬은
              순서에 쓰지 않아요.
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
