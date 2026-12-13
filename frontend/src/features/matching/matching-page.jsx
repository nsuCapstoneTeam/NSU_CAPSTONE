import { useEffect, useEffectEvent, useRef } from 'react';
import Icon from '../../components/common/icon.jsx';
import PageHeading from '../../components/common/page-heading.jsx';
import StagePhotos from '../../components/common/stage-photos.jsx';
import RecommendationList from './components/recommendation-list.jsx';
import {
  AXES,
  EMPTY_SELECTION,
  NOT_READY_NOTE,
  describeSelection,
  hasCondition,
  hasNotReady,
  splitOptions,
  toggleChoice,
} from './music-conditions.js';
import { useInstantRecommendation } from './use-instant-recommendation.js';
import './matching-stage.css';
import './instant-search.css';

// 보컬은 곡에 들리는 목소리이지 아티스트의 성별이 아니다 (ADR recommendation_search_input/00 결정 3)
const VOCAL_HINT = '곡에 들리는 목소리예요. 아티스트의 성별을 고르는 칸이 아니에요.';

// 행사 관계자용 검색창 즉시 추천 화면 (NSU-126, 계약 docs/api/02 §8)
// 왼쪽에서 음악 조건(행사 종류·장르·분위기·템포·보컬)을 고르고, 오른쪽에 추천 곡 목록을 보여 준다.
// 행사를 등록하지 않아도 되고, 일정·지역·예산은 평가하지 않는다.
// search·setSearch: 즉시 추천 상태 (App이 보관하므로 다른 화면에 다녀와도 고르던 조건·진행 중 검색·결과 유지)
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
  const resultsRef = useRef(null);
  const canSearch = hasCondition(selection);
  const changed = state.isChanged(selection);

  async function submit(event) {
    event.preventDefault();
    if (!canSearch || loading) return;
    if (await state.run(selection)) resultsRef.current?.focus();
  }

  return (
    <div className="stage-scope match-stage">
      <StagePhotos active={results ? 2 : 1} />
      <div className="match-stage-inner">
        <PageHeading
          eyebrow="FIND YOUR MATCH"
          title="원하는 음악을 골라 주세요"
          description="음악 조건을 고르면 어울리는 곡을 바로 찾아 드려요. 행사를 등록하지 않아도 돼요."
        />
        <div className="matching-layout">
          <aside>
            <form
              className="panel match-form instant-form"
              onSubmit={submit}
              aria-busy={loading}
            >
              <div className="form-heading">
                <h2>음악 조건</h2>
                <button
                  type="button"
                  className="text-button"
                  disabled={loading}
                  onClick={() => setSelection(EMPTY_SELECTION)}
                >
                  선택 지우기
                </button>
              </div>
              {hasNotReady() && <p className="instant-hint instant-not-ready-note">&apos;준비 중&apos;은 {NOT_READY_NOTE}</p>}
              {AXES.map((axis) => {
                const { ready, notReady } = splitOptions(axis);
                const chosenCount = axis.multiple
                  ? selection[axis.key].filter((code) => ready.some(([value]) => value === code)).length
                  : 0;
                return (
                  <fieldset
                    key={axis.key}
                    className="instant-axis"
                    disabled={loading}
                  >
                    <legend>
                      {axis.label}
                      <small>{ready.length === 0 ? '준비 중' : axis.multiple ? `${axis.max}개까지` : '하나만'}</small>
                    </legend>
                    {axis.key === 'vocal' && <p className="instant-hint">{VOCAL_HINT}</p>}
                    {ready.length > 0 && (
                      <div className="instant-chips">
                        {ready.map(([code, name]) => {
                          const chosen = axis.multiple
                            ? selection[axis.key].includes(code)
                            : selection[axis.key] === code;
                          const full = axis.multiple && !chosen && chosenCount >= axis.max;
                          return (
                            <label
                              key={code}
                              className="instant-chip"
                            >
                              <input
                                type="checkbox"
                                checked={chosen}
                                disabled={full}
                                onChange={() => setSelection((prev) => toggleChoice(prev, axis.key, code))}
                              />
                              {axis.key === 'genres' && (
                                <span
                                  className="genre-dot"
                                  style={{ background: `var(--genre-${code.toLowerCase()})` }}
                                  aria-hidden="true"
                                />
                              )}
                              {name}
                            </label>
                          );
                        })}
                      </div>
                    )}
                    {notReady.length > 0 && (
                      <div className="instant-not-ready">
                        <span aria-hidden="true">준비 중</span>
                        <ul aria-label={`${axis.label} 준비 중인 선택지`}>
                          {notReady.map(([code, name]) => (
                            <li key={code}>{name}</li>
                          ))}
                        </ul>
                      </div>
                    )}
                  </fieldset>
                );
              })}
              {/* 고른 단어를 한 문장으로 (화면 표시 전용, 서버에는 코드만 보냄) */}
              <div
                className={`instant-sentence${canSearch ? '' : ' is-empty'}`}
                aria-live="polite"
              >
                <span>찾는 음악</span>
                <p>
                  {canSearch
                    ? describeSelection(selection)
                    : '조건을 하나 이상 고르면 여기에 한 문장으로 보여 드려요. 행사 종류 \'기타\'만으로는 검색할 수 없어요.'}
                </p>
              </div>
              <button
                className="primary full"
                type="submit"
                disabled={!canSearch || loading}
              >
                <Icon
                  name="search"
                  size={18}
                />{' '}
                {loading ? '추천을 찾는 중…' : '이 조건으로 추천받기'}
              </button>
              {loading && (
                <p
                  className="field-note"
                  role="status"
                >
                  30초 넘게 걸릴 수 있어요. 이 화면을 나가도 검색은 끝까지 처리돼요.
                </p>
              )}
            </form>
          </aside>

          <section
            className="match-results"
            ref={resultsRef}
            tabIndex={-1}
            aria-label="추천 결과"
            aria-busy={loading}
          >
            {state.isDemo && (
              <div className="model-note">
                <Icon
                  name="music"
                  size={19}
                />
                <p>
                  <strong>지금은 체험판이에요.</strong>
                  <br />
                  서버에 연결하지 않아 결과는 예시 값이에요.
                </p>
              </div>
            )}

            {failure && (
              <div
                className="instant-failure"
                role="alert"
              >
                <Icon
                  name="info"
                  size={18}
                />
                <p>{failure.text}</p>
              </div>
            )}

            {loading ? (
              <div
                className="instant-skeleton"
                aria-hidden="true"
              >
                <span />
                <span />
                <span />
              </div>
            ) : !results ? (
              <div className="empty-state match-empty">
                <div className="empty-icon">
                  <Icon
                    name="search"
                    size={32}
                  />
                </div>
                <h2>찾는 음악을 골라 주세요</h2>
                <p>
                  왼쪽에서 음악 조건을 고르면 어울리는 곡과
                  <br />왜 어울리는지 근거를 보여 드려요.
                </p>
              </div>
            ) : (
              <>
                <div className="instant-head">
                  <div>
                    <p className="instant-count">
                      <strong>추천 곡 {results.recommendations.length}곡</strong>
                      <span>음악 유사도 순</span>
                    </p>
                    <p className="instant-searched">{describeSelection(last.selection)}</p>
                  </div>
                  <p className="instant-scope">행사 일정·지역·예산은 확인하지 않은 결과예요.</p>
                </div>
                {changed && (
                  <p className="instant-changed">
                    <Icon
                      name="refresh"
                      size={16}
                    />
                    고른 조건이 바뀌었어요. 다시 추천받으면 바뀐 조건으로 찾아요.
                  </p>
                )}
                {results.recommendations.length === 0 ? (
                  <div className="empty-state match-empty">
                    <h2>지금 추천할 수 있는 곡이 없습니다</h2>
                    <p>음악 조건은 순위를 정하는 데 쓰여서, 조건을 바꿔도 같은 결과일 수 있어요.</p>
                  </div>
                ) : (
                  <>
                    {state.isDemo && (
                      <p className="rec-sound-note">체험판의 곡 듣기는 실제 곡 대신 그 곡의 박자를 짧은 소리로 들려줘요.</p>
                    )}
                    <RecommendationList
                      key={last.searchedAt}
                      items={results.recommendations}
                      playback={state.isDemo ? 'demo' : results.isPlaybackEnabled ? 'stream' : null}
                      fetchAudioUrl={state.fetchAudioUrl}
                      savedArtists={savedArtists}
                      offer={offer}
                      showTrustLink={!state.isDemo}
                    />
                  </>
                )}
              </>
            )}
          </section>
        </div>
      </div>
    </div>
  );
}
