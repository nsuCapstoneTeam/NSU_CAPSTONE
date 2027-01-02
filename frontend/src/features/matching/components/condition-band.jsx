import { AXES, choiceLabel } from '../music-conditions.js';
import { genreShortName } from '../genre-palette.js';
import { optionColor, zoneColors } from '../condition-style.js';
import GlassCd from './glass-cd.jsx';

// 찾는 중과 결과 화면 맨 위의 고른 조건 띠 (NSU-277)
// 작은 유리 CD, 질문마다 고른 것(칩), [조건 바꾸기]. 칩을 누르면 그 질문으로 고치러 간다
// selection: 띠에 보일 조건 (결과 화면은 검색한 조건), onEdit(stepIndex): 칩 누름, onRestart: 조건 바꾸기
// disabled: 찾는 중에는 누를 수 없다
export default function ConditionBand({ selection, onEdit, onRestart, disabled = false }) {
  return (
    <div className="mf-band">
      <GlassCd
        zones={zoneColors(selection)}
        className="mf-band-cd"
      />
      <div className="mf-band-body">
        <p className="mf-band-title">
          고른 조건 <span>누르면 그 질문으로 가요</span>
        </p>
        <ul className="mf-band-chips">
          {AXES.map((axis, index) => {
            const value = selection[axis.key];
            const codes = Array.isArray(value) ? value : value ? [value] : [];
            const text = codes.length
              ? codes
                  .map((code) => (axis.key === 'genres' ? genreShortName(code) : choiceLabel(axis.key, code)))
                  .join(', ')
              : '고르지 않음';
            return (
              <li key={axis.key}>
                <button
                  type="button"
                  className={`mf-chip${codes.length ? '' : ' is-none'}`}
                  disabled={disabled}
                  aria-label={`${axis.label}: ${text}. 이 질문 고치기`}
                  onClick={() => onEdit(index)}
                >
                  <span
                    className="mf-chip-dots"
                    aria-hidden="true"
                  >
                    {(codes.length ? codes : [null]).map((code, i) => (
                      <span
                        key={code ?? i}
                        style={code ? { background: optionColor(axis.key, code)?.fill } : undefined}
                      />
                    ))}
                  </span>
                  <span className="mf-chip-key">{axis.label}</span>
                  <strong>{text}</strong>
                </button>
              </li>
            );
          })}
        </ul>
      </div>
      <button
        type="button"
        className="mf-secondary mf-band-restart"
        disabled={disabled}
        onClick={onRestart}
      >
        조건 바꾸기
      </button>
    </div>
  );
}
