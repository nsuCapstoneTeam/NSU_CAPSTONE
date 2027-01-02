import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { AXES, choiceLabel, describeSelection, hasCondition, toggleChoice } from '../music-conditions.js';
import {
  AUTO_ADVANCE_MS,
  STEP_COUNT,
  choiceAnnouncement,
  primaryAction,
  shouldAutoAdvance,
  showQuickSearch,
  stepLabel,
} from '../condition-flow.js';
import { QUESTIONS, headlineColors, optionColor, zoneColors } from '../condition-style.js';
import ChoiceIcon from './choice-icon.jsx';
import GlassCd from './glass-cd.jsx';

// 보컬은 곡에 들리는 목소리이지 아티스트의 성별이 아니다 (ADR recommendation_search_input/00 결정 3)
const VOCAL_HINT = '곡에 들리는 목소리예요. 아티스트의 성별을 고르는 칸이 아니에요.';
const FULL_NOTE = '3개를 다 골랐어요. 바꾸려면 고른 것 하나를 먼저 빼 주세요.';
const CANNOT_SEARCH = "조건을 하나 이상 골라야 추천받을 수 있어요. 행사 종류 '기타'만으로는 찾을 수 없어요.";

// 음악 조건을 한 질문씩 고르는 화면 (NSU-277, Figma '매칭 조건 고르기 · 최종 시안')
// 왼쪽 유리 CD 둘레가 고른 색으로 채워지고, 오른쪽에 지금 질문과 선택지 아이콘 칸이 있다.
// selection·onSelect: 고르는 중인 조건(App 보관)과 바꾸기, step·onStep: 지금 질문 번호(0~4)
// editing: 결과 화면의 조건 칩을 눌러 고치러 왔는지 (고른 뒤 넘어가지 않고 다시 추천받기)
// hasResults: 마지막 결과가 있는지 ([결과로 돌아가기]), onSearch: 추천받기, onBack: 결과로 돌아가기
// failure: 검색 실패 안내 { text } 또는 null
// focusOnMount: 결과나 찾는 중에서 넘어와 그려질 때 지금 질문 제목으로 초점을 옮길지 (화면에 처음 들어올 때는 옮기지 않음)
export default function ConditionPicker({
  selection,
  onSelect,
  step,
  onStep,
  editing = false,
  hasResults = false,
  onSearch,
  onBack,
  failure = null,
  focusOnMount = false,
}) {
  const axis = AXES[step];
  const question = QUESTIONS[axis.key];
  // 막 고른 선택지: CD 가운데에 0.5초 보이는 아이콘, 솟는 막대
  const [peek, setPeek] = useState(null);
  const [announce, setAnnounce] = useState('');
  const timerRef = useRef(null);
  const peekSeq = useRef(0);
  const headingRef = useRef(null);
  const focusHeading = useRef(focusOnMount);
  const chosen = selection[axis.key];
  const chosenList = Array.isArray(chosen) ? chosen : chosen ? [chosen] : [];
  const full = axis.multiple && chosenList.length >= axis.max;
  const action = primaryAction(step, selection, { editing });
  const quick = showQuickSearch(step, selection, { editing });
  const headline = headlineColors(axis.key, selection);
  const zones = zoneColors(selection);

  // 화면을 떠나면 넘어가기 예약을 지운다
  useEffect(() => () => clearTimeout(timerRef.current), []);

  // 질문이 바뀌면(넘어가기, 이전, 다음) 새 한글 질문으로 초점을 옮긴다. 처음 그릴 때는 focusOnMount일 때만 옮긴다
  useLayoutEffect(() => {
    if (!focusHeading.current) return;
    focusHeading.current = false;
    headingRef.current?.focus({ preventScroll: true });
  }, [step]);

  function goTo(next) {
    clearTimeout(timerRef.current);
    setPeek(null);
    focusHeading.current = true;
    onStep(Math.min(STEP_COUNT - 1, Math.max(0, next)));
  }

  function pick(code) {
    clearTimeout(timerRef.current);
    const after = toggleChoice(selection, axis.key, code);
    if (after === selection) return;
    onSelect(after);
    const value = after[axis.key];
    const picked = Array.isArray(value) ? value.includes(code) : value === code;
    if (!picked) {
      setPeek(null);
      setAnnounce(`${choiceLabel(axis.key, code)} 선택을 뺐어요.`);
      return;
    }
    const slot = Array.isArray(value) ? value.indexOf(code) : 0;
    setPeek({ code, zone: step, slot, key: (peekSeq.current += 1) });
    if (shouldAutoAdvance(axis.key, selection, after, { editing })) {
      setAnnounce(choiceAnnouncement(axis.key, code, step + 1));
      timerRef.current = setTimeout(() => goTo(step + 1), AUTO_ADVANCE_MS);
    } else {
      setAnnounce(choiceAnnouncement(axis.key, code));
      timerRef.current = setTimeout(() => setPeek(null), AUTO_ADVANCE_MS);
    }
  }

  function runPrimary() {
    if (action.kind === 'search') onSearch();
    else goTo(step + 1);
  }

  return (
    <div className="mf-pick">
      <div className="mf-pick-disc">
        <GlassCd
          zones={zones}
          step={step + 1}
          fresh={peek ? { zone: peek.zone, slot: peek.slot } : null}
          breathe
          className="mf-pick-cd"
        >
          {peek ? (
            <span
              key={peek.key}
              className="mf-peek"
            >
              <span style={{ color: optionColor(axis.key, peek.code)?.fill }}>
                <ChoiceIcon
                  code={peek.code}
                  size={44}
                />
              </span>
              <strong>{choiceLabel(axis.key, peek.code)}</strong>
            </span>
          ) : (
            <span className="mf-step">
              <small>{stepLabel(step)}</small>
              <strong>{axis.label}</strong>
            </span>
          )}
        </GlassCd>
      </div>

      <section
        key={step}
        className="mf-question"
        aria-labelledby="mf-question-title"
      >
        <div className="mf-question-top">
          <p
            className="mf-question-en"
            lang="en"
            aria-hidden="true"
            style={headline ? { '--headline': headline.light, '--headline-dark': headline.dark } : undefined}
          >
            {question.en}
          </p>
          <p
            className="mf-question-step"
            aria-hidden="true"
          >
            {stepLabel(step)} {axis.label}
          </p>
        </div>
        <h2
          id="mf-question-title"
          ref={headingRef}
          tabIndex={-1}
        >
          <span className="mf-sr-only">
            {STEP_COUNT}단계 중 {step + 1}단계,{' '}
          </span>
          {question.ko}
        </h2>
        <p className="mf-question-help">{question.help}</p>
        {axis.key === 'vocal' && <p className="mf-question-hint">{VOCAL_HINT}</p>}
        <div
          className={`mf-tiles is-${axis.key}`}
          role="group"
          aria-labelledby="mf-question-title"
        >
          {axis.options.map(([code, name]) => {
            const on = chosenList.includes(code);
            const color = optionColor(axis.key, code);
            return (
              <button
                key={code}
                type="button"
                className={`mf-tile${on ? ' is-on' : ''}`}
                aria-pressed={on}
                disabled={full && !on}
                style={{ '--fill': color?.fill, '--deep': color?.deep }}
                onClick={() => pick(code)}
              >
                <ChoiceIcon code={code} />
                <span>{name}</span>
                {on && (
                  <svg
                    className="mf-tile-check"
                    viewBox="0 0 20 20"
                    aria-hidden="true"
                    focusable="false"
                  >
                    <circle
                      cx="10"
                      cy="10"
                      r="10"
                    />
                    <path d="M5.5 10.2 L8.6 13.2 L14.5 7.2" />
                  </svg>
                )}
              </button>
            );
          })}
        </div>
        {full && <p className="mf-question-note">{FULL_NOTE}</p>}
      </section>

      <div className="mf-bar">
        <div
          className="mf-bar-sentence"
          aria-live="polite"
        >
          <span>지금까지 고른 조건</span>
          <p className={hasCondition(selection) ? undefined : 'is-empty'}>
            {hasCondition(selection) ? describeSelection(selection) : '아직 고른 조건이 없어요.'}
          </p>
        </div>
        <div className="mf-bar-actions">
          {step > 0 && (
            <button
              type="button"
              className="mf-ghost"
              onClick={() => goTo(step - 1)}
            >
              이전
            </button>
          )}
          {hasResults && (
            <button
              type="button"
              className="mf-ghost"
              onClick={onBack}
            >
              결과로 돌아가기
            </button>
          )}
          {quick && (
            <button
              type="button"
              className="mf-secondary"
              onClick={onSearch}
            >
              바로 추천받기
            </button>
          )}
          <button
            type="button"
            className="mf-primary"
            disabled={action.disabled}
            onClick={runPrimary}
          >
            {action.label}
          </button>
        </div>
        {action.disabled && <p className="mf-bar-note">{CANNOT_SEARCH}</p>}
        {failure && (
          <p
            className="mf-bar-failure"
            role="alert"
          >
            {failure.text}
          </p>
        )}
      </div>

      <p
        className="mf-sr-only"
        aria-live="polite"
      >
        {announce}
      </p>
    </div>
  );
}
