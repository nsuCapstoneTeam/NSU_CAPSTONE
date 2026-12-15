import { useEffect, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import { PROVINCES } from '../../../data/regions.js';
import { districtsOf } from '../../my-page/event-place.js';
import {
  FILTER_AXES,
  MULTI_CHOICES,
  VISIBILITY_CHOICES,
  appliedChips,
  dateProblem,
  feeProblem,
  isAxisActive,
  pillLabel,
  toggleChoice,
} from '../search-filters.js';

// 행사 찾기 조건 줄 (NSU-229 PR 3b, Figma 'NSU-229 행사 찾기 조건')
// - 버튼 6개(기간, 지역, 장르, 행사 종류, 최소 출연료, 공개 범위). 누르면 아래로 고르는 칸이 펼쳐짐 (한 번에 하나)
// - 고르면 바로 적용 (적용 버튼 없음). 날짜는 고른 때, 출연료는 Enter나 칸을 벗어날 때
// - 펼친 칸은 Esc나 칸 밖을 누르면 닫힘. Esc는 포커스를 그 조건 버튼으로 돌려줌 (화면의 Esc 한 단계 위로는 막음)
// - 고른 조건은 줄 아래 칩으로 보이고, ×로 하나씩 뺌
// filters·onChange(next): 조건 값 (search-filters.js), province·district·onRegion(province, district): 지도와 같은 지역
// regionText: 지역 버튼 글자 ('서울 마포구', 없으면 ''), onClearAll: [조건 지우기] (지역까지)
const PANEL_WIDTH = 320;
const buttonId = (axis) => `es-filter-${axis}`;

export default function SearchFilters({ filters, onChange, province, district, onRegion, regionText, onClearAll }) {
  // 펼친 조건 { axis, left, top } 또는 null
  const [open, setOpen] = useState(null);
  const rootRef = useRef(null);
  const chips = [
    ...(province ? [{ id: 'region', label: `지역: ${regionText}`, remove: () => onRegion('', '') }] : []),
    ...appliedChips(filters).map((chip) => ({ ...chip, remove: () => onChange(chip.without(filters)) })),
  ];
  const anyActive = chips.length > 0;

  const focusButton = (axis) => window.requestAnimationFrame(() => document.getElementById(buttonId(axis))?.focus());

  function toggle(axis, event) {
    if (open?.axis === axis) {
      setOpen(null);
      return;
    }
    // 펼친 칸을 누른 버튼 아래에 둠. 오른쪽 끝을 넘으면 줄 안으로 당김
    const button = event.currentTarget;
    const width = rootRef.current?.clientWidth ?? PANEL_WIDTH;
    const left = Math.max(0, Math.min(button.offsetLeft, width - PANEL_WIDTH));
    setOpen({ axis, left, top: button.offsetTop + button.offsetHeight + 8 });
  }

  // 적던 출연료가 있으면 닫기 전에 칸을 벗어나게 해 적용 (닫힌 뒤에는 blur가 오지 않음)
  const leavePanel = () => {
    const active = document.activeElement;
    if (active instanceof HTMLElement && document.getElementById('es-filter-panel')?.contains(active)) active.blur();
  };

  function close(returnFocus) {
    const axis = open?.axis;
    leavePanel();
    setOpen(null);
    if (returnFocus && axis) focusButton(axis);
  }

  // 칸 밖을 누르면 닫음 (포커스는 누른 곳으로)
  useEffect(() => {
    if (!open) return undefined;
    const onDown = (e) => {
      if (rootRef.current?.contains(e.target)) return;
      leavePanel();
      setOpen(null);
    };
    document.addEventListener('pointerdown', onDown);
    return () => document.removeEventListener('pointerdown', onDown);
  }, [open]);

  function onKeyDown(e) {
    if (e.key !== 'Escape' || !open) return;
    // 화면의 Esc(한 단계 위로)가 함께 돌지 않게
    e.preventDefault();
    close(true);
  }

  function removeChip(chip) {
    // 펼친 칸이 있으면 닫음 (뺀 조건의 칸이 예전 값을 보이지 않게)
    setOpen(null);
    chip.remove();
    // 뺀 조건의 버튼으로 포커스 (칩이 사라져 포커스를 잃지 않게)
    focusButton(chip.id.split('-')[0]);
  }

  function clearAll() {
    setOpen(null);
    onClearAll();
    focusButton(FILTER_AXES[0][0]);
  }

  return (
    <div
      className="es-filters"
      ref={rootRef}
      onKeyDown={onKeyDown}
    >
      <div
        className="es-filter-bar"
        role="group"
        aria-labelledby="es-filter-title"
      >
        <span
          id="es-filter-title"
          className="es-filter-title"
        >
          조건
        </span>
        {FILTER_AXES.map(([axis, name]) => {
          const active = isAxisActive(axis, filters, regionText);
          const label = pillLabel(axis, filters, regionText);
          return (
            <button
              key={axis}
              type="button"
              id={buttonId(axis)}
              className={`es-filter-pill${active ? ' is-active' : ''}`}
              aria-expanded={open?.axis === axis}
              aria-controls={open?.axis === axis ? 'es-filter-panel' : undefined}
              // '12.18~12.31'처럼 축 이름이 없는 요약이면 이름을 앞에 붙여 읽음 ('장르 2'는 그대로)
              aria-label={active && !label.startsWith(name) ? `${name}: ${label}` : undefined}
              onClick={(e) => toggle(axis, e)}
            >
              {label}
              <Icon
                name="chevron-down"
                size={14}
              />
            </button>
          );
        })}
        {anyActive && (
          <button
            type="button"
            className="text-button es-filter-clear"
            onClick={clearAll}
          >
            조건 지우기
          </button>
        )}
      </div>

      {open && (
        <FilterPanel
          key={open.axis}
          axis={open.axis}
          style={{ left: open.left, top: open.top }}
          filters={filters}
          onChange={onChange}
          province={province}
          district={district}
          onRegion={onRegion}
        />
      )}

      {anyActive && (
        <ul
          className="es-filter-chips"
          aria-label="고른 조건"
        >
          {chips.map((chip) => (
            <li key={chip.id}>
              {chip.label}
              <button
                type="button"
                aria-label={`${chip.label} 조건 빼기`}
                onClick={() => removeChip(chip)}
              >
                <Icon
                  name="close"
                  size={14}
                />
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

// 펼친 칸 하나. 날짜·출연료는 적는 동안의 값을 따로 두고, 맞는 값일 때만 적용
function FilterPanel({ axis, style, filters, onChange, province, district, onRegion }) {
  const name = FILTER_AXES.find(([id]) => id === axis)[1];
  const [from, setFrom] = useState(filters.dateFrom);
  const [to, setTo] = useState(filters.dateTo);
  const [fee, setFee] = useState(filters.feeMin);
  const [feeTouched, setFeeTouched] = useState(false);
  const firstRef = useRef(null);
  // 펼치면 첫 칸으로 포커스
  useEffect(() => {
    firstRef.current?.focus();
  }, []);

  const datesWrong = dateProblem(from, to);
  function changeDate(nextFrom, nextTo) {
    setFrom(nextFrom);
    setTo(nextTo);
    if (!dateProblem(nextFrom, nextTo)) onChange({ ...filters, dateFrom: nextFrom, dateTo: nextTo });
  }

  const feeWrong = feeTouched ? feeProblem(fee) : '';
  function applyFee() {
    setFeeTouched(true);
    if (!feeProblem(fee)) onChange({ ...filters, feeMin: String(fee).trim() });
  }

  return (
    <div
      id="es-filter-panel"
      className="es-filter-panel"
      role="group"
      aria-label={`${name} 조건`}
      style={style}
    >
      <p className="es-filter-panel-title">{name}</p>

      {axis === 'date' && (
        <>
          <div className="es-filter-row">
            <label>
              <span>시작 날짜부터</span>
              <input
                ref={firstRef}
                type="date"
                min="2000-01-01"
                max="2099-12-31"
                value={from}
                onChange={(e) => changeDate(e.target.value, to)}
                aria-invalid={Boolean(datesWrong) || undefined}
                aria-describedby="es-filter-date-note"
              />
            </label>
            <span aria-hidden="true">~</span>
            <label>
              <span>까지</span>
              <input
                type="date"
                min="2000-01-01"
                max="2099-12-31"
                value={to}
                onChange={(e) => changeDate(from, e.target.value)}
                aria-invalid={Boolean(datesWrong) || undefined}
                aria-describedby="es-filter-date-note"
              />
            </label>
          </div>
          <small
            id="es-filter-date-note"
            className={datesWrong ? 'is-error' : undefined}
            role={datesWrong ? 'alert' : undefined}
          >
            {datesWrong || '행사 시작 날짜로 찾아요. 한쪽만 적어도 돼요.'}
          </small>
        </>
      )}

      {axis === 'region' && (
        <>
          <div className="es-filter-row">
            <label>
              <span>시·도</span>
              <select
                ref={firstRef}
                value={province}
                onChange={(e) => onRegion(e.target.value, '')}
              >
                <option value="">전국</option>
                {PROVINCES.map((p) => (
                  <option
                    key={p.code}
                    value={p.code}
                  >
                    {p.name}
                  </option>
                ))}
              </select>
            </label>
            <label>
              <span>시·군·구</span>
              <select
                value={district}
                disabled={!province}
                onChange={(e) => onRegion(province, e.target.value)}
              >
                <option value="">{province ? '시·도 전체' : '시·도를 먼저 골라 주세요'}</option>
                {province &&
                  districtsOf(province).map((d) => (
                    <option
                      key={d.code}
                      value={d.code}
                    >
                      {d.name}
                    </option>
                  ))}
              </select>
            </label>
          </div>
          <small>지도에서 고른 지역과 같은 값이에요. 여기서 고르면 지도도 그 지역으로 들어가요.</small>
        </>
      )}

      {(axis === 'genres' || axis === 'eventTypes') && (
        <>
          <ul className="es-filter-checks">
            {MULTI_CHOICES[axis].map(([code, label], i) => (
              <li key={code}>
                <label>
                  <input
                    ref={i === 0 ? firstRef : undefined}
                    type="checkbox"
                    checked={filters[axis].includes(code)}
                    onChange={() => onChange(toggleChoice(filters, axis, code))}
                  />
                  {label}
                </label>
              </li>
            ))}
          </ul>
          <small>고른 것 중 하나라도 맞으면 나와요.</small>
        </>
      )}

      {axis === 'feeMin' && (
        <>
          <div className="es-filter-row">
            <label>
              <span>출연료</span>
              <input
                ref={firstRef}
                type="text"
                inputMode="numeric"
                value={fee}
                onChange={(e) => setFee(e.target.value)}
                onBlur={applyFee}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    applyFee();
                  }
                }}
                aria-invalid={Boolean(feeWrong) || undefined}
                aria-describedby="es-filter-fee-note"
              />
            </label>
            <span>만 원 이상</span>
          </div>
          <small
            id="es-filter-fee-note"
            className={feeWrong ? 'is-error' : undefined}
            role={feeWrong ? 'alert' : undefined}
          >
            {feeWrong || '예산 최대가 이보다 적은 행사는 빠져요. 비우면 조건을 빼요.'}
          </small>
        </>
      )}

      {axis === 'visibility' && (
        <ul className="es-filter-checks">
          {VISIBILITY_CHOICES.map(([value, label]) => (
            <li key={value || 'all'}>
              <label>
                <input
                  ref={filters.visibility === value ? firstRef : undefined}
                  type="radio"
                  name="es-filter-visibility"
                  checked={filters.visibility === value}
                  onChange={() => onChange({ ...filters, visibility: value })}
                />
                {label}
              </label>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
