import { useEffect, useEffectEvent, useRef, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import ConditionBand from './components/condition-band.jsx';
import ConditionPicker from './components/condition-picker.jsx';
import GlassCd from './components/glass-cd.jsx';
import TurntableResults from './components/turntable-results.jsx';
import { zoneColors } from './condition-style.js';
import { initialPicking, pageView } from './condition-flow.js';
import { EMPTY_SELECTION, describeSelection, hasCondition } from './music-conditions.js';
import { useInstantRecommendation } from './use-instant-recommendation.js';
import './glass-flow.css';

// 행사 관계자용 검색창 즉시 추천 화면 (NSU-126, 계약 docs/api/02 §8)
// NSU-277: 음악 조건을 유리 CD와 함께 한 질문씩 고르고(ConditionPicker), 찾는 중과 결과는 따로 보여 준다.
// 결과는 턴테이블 + 곡 목록(TurntableResults)이다. 행사를 등록하지 않아도 되고, 일정, 지역, 예산은 평가하지 않는다.
// search·setSearch: 즉시 추천 상태 (App이 보관하므로 다른 화면에 다녀와도 고르던 조건, 진행 중 검색, 결과 유지)
// sessionKey: 지금 계정과 로그인 세션. 바뀌면 앞 세션의 조건과 결과를 보이지 않는다
// savedArtists: 관심 아티스트 (use-saved-artists.js, NSU-260). 이 화면에 들어올 때 저장 목록을 읽음
// offer: 아티스트 정보 창의 [섭외 요청 보내기] { myEvents, notify, onAddEvent } (NSU-265)
export default function Matching({ search, setSearch, sessionKey, savedArtists = null, offer = null }) {
  const state = useInstantRecommendation(search, setSearch, sessionKey);
  const loadSaved = useEffectEvent(() => savedArtists?.refresh());
  useEffect(() => {
    loadSaved();
  }, []);
  const { selection, setSelection, last, loading, failure } = state;
  const results = last?.results ?? null;
  // 질문 화면을 보고 있는지 (결과가 있으면 처음에는 결과를 보여 준다), 지금 질문, 결과에서 고치러 왔는지
  const [picking, setPicking] = useState(() => initialPicking({ hasResults: Boolean(results), loading }));
  const [step, setStep] = useState(0);
  const [editing, setEditing] = useState(false);
  // 질문 화면이 새로 그려질 때 제목으로 초점을 옮길지 (결과나 찾는 중에서 넘어온 경우. 처음 들어올 때는 false)
  const [pickerFocus, setPickerFocus] = useState(false);
  const resultsRef = useRef(null);
  // 결과 화면이 그려진 뒤 결과 칸으로 초점을 옮길지 (검색 성공, 결과로 돌아가기)
  const focusResults = useRef(false);
  const view = pageView({ loading, hasResults: Boolean(results), picking });

  useEffect(() => {
    if (view !== 'results' || !focusResults.current) return;
    focusResults.current = false;
    resultsRef.current?.focus();
  }, [view]);

  async function runSearch() {
    if (!hasCondition(selection) || loading) return;
    setPicking(false);
    setEditing(false);
    setPickerFocus(true);
    focusResults.current = true;
    if (!(await state.run(selection))) focusResults.current = false;
  }

  function openPicker(index, editingStep) {
    setStep(index);
    setEditing(editingStep);
    setPickerFocus(true);
    setPicking(true);
  }
  const edit = (index) => openPicker(index, true);
  const restart = () => openPicker(0, false);

  return (
    <div className="mf-flow">
      <div className="mf-flow-inner">
        <h1 className="mf-sr-only">아티스트 매칭</h1>

        {view === 'pick' && (
          <ConditionPicker
            selection={selection}
            onSelect={setSelection}
            step={step}
            onStep={setStep}
            editing={editing}
            hasResults={Boolean(results)}
            onSearch={runSearch}
            onBack={() => {
              setEditing(false);
              focusResults.current = true;
              setPicking(false);
            }}
            failure={results ? null : failure}
            focusOnMount={pickerFocus}
          />
        )}

        {view === 'loading' && (
          <div
            className="mf-loading"
            aria-busy="true"
          >
            <ConditionBand
              selection={selection}
              onEdit={edit}
              onRestart={restart}
              disabled
            />
            <GlassCd
              zones={zoneColors(selection)}
              spin
              breathe
              className="mf-loading-cd"
            />
            <div role="status">
              <p className="mf-loading-title">추천을 찾는 중이에요</p>
              <p className="mf-loading-text">30초 넘게 걸릴 수 있어요. 이 화면을 나가도 검색은 끝까지 처리돼요.</p>
            </div>
          </div>
        )}

        {view === 'results' && (
          <section
            className="mf-results"
            ref={resultsRef}
            tabIndex={-1}
            aria-label="추천 결과"
          >
            <ConditionBand
              selection={last.selection}
              onEdit={edit}
              onRestart={restart}
            />
            {state.isDemo && (
              <p className="mf-demo">
                <Icon
                  name="music"
                  size={18}
                />
                <span>
                  <strong>지금은 체험판이에요.</strong> 서버에 연결하지 않아 결과는 예시 값이에요. 곡 듣기는 실제 곡
                  대신 그 곡의 박자를 짧은 소리로 들려줘요.
                </span>
              </p>
            )}
            {failure && (
              <p
                className="mf-alert"
                role="alert"
              >
                <Icon
                  name="info"
                  size={18}
                />
                {failure.text}
              </p>
            )}
            {state.isChanged(selection) && (
              <div className="mf-changed">
                <p>
                  <Icon
                    name="refresh"
                    size={16}
                  />
                  고른 조건이 바뀌었어요: {describeSelection(selection) || '고른 조건 없음'}
                </p>
                <button
                  type="button"
                  className="mf-secondary"
                  disabled={!hasCondition(selection)}
                  onClick={runSearch}
                >
                  바뀐 조건으로 다시 추천받기
                </button>
              </div>
            )}
            <p className="mf-scope">행사 일정, 지역, 예산은 확인하지 않은 결과예요.</p>
            {results.recommendations.length === 0 ? (
              <div className="mf-empty">
                <h2>지금 추천할 수 있는 곡이 없습니다</h2>
                <p>음악 조건은 순위를 정하는 데 쓰여서, 조건을 바꿔도 같은 결과일 수 있어요.</p>
                <button
                  type="button"
                  className="mf-secondary"
                  onClick={() => {
                    setSelection(EMPTY_SELECTION);
                    restart();
                  }}
                >
                  처음부터 다시 고르기
                </button>
              </div>
            ) : (
              <TurntableResults
                key={last.searchedAt}
                items={results.recommendations}
                selection={last.selection}
                playback={state.isDemo ? 'demo' : results.isPlaybackEnabled ? 'stream' : null}
                fetchAudioUrl={state.fetchAudioUrl}
                savedArtists={savedArtists}
                offer={offer}
                showTrustLink={!state.isDemo}
              />
            )}
          </section>
        )}
      </div>
    </div>
  );
}
