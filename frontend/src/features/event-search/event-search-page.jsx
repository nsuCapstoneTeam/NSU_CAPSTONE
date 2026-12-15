import { useEffect, useEffectEvent, useMemo, useRef, useState } from 'react';
import Icon from '../../components/common/icon.jsx';
import PageHeading from '../../components/common/page-heading.jsx';
import SoundWave from '../../components/common/sound-wave.jsx';
import ApplyPanel from '../offers/components/apply-panel.jsx';
import { offersApi } from '../offers/offers-api.js';
import EventDetail from './components/event-detail.jsx';
import EventList from './components/event-list.jsx';
import EventPlacePanel from './components/event-place-panel.jsx';
import SearchFilters from './components/search-filters.jsx';
import { DEMO_PUBLIC_EVENTS } from './event-search-data.js';
import {
  countMap,
  dateParts,
  districtName,
  eventsIn,
  provinceName,
  publicEvents,
  venuePoint,
} from './event-search.js';
import { countIn, districtCounts, eventSearchApi, provinceCounts, searchErrorOf } from './event-search-api.js';
import { EMPTY_FILTERS, filterParams, hasFilters, matchesFilters } from './search-filters.js';
import { useEventSearch } from './use-event-search.js';
import { useMapData } from './map/map-loaders.js';
import MapSource from './map/map-source.jsx';
import RegionMap from './map/region-map.jsx';
import { PROVINCES } from '../../data/regions.js';
import './event-search.css';

// 행사 찾기 (NSU-116, 아티스트용): 지역 지도 → 행사 목록 → 장소 보기 → 행사 상세
// 지도(NSU-117): 전국 시·도 지도에서 시·도를 누르면 그 시·도의 시·군·구 지도와 목록으로 바뀌고,
// 시·군·구를 누르면 목록이 그 시·군·구 행사만 남습니다. Figma '행사 찾기 · 시안'의 '3D 지도' 화면.
// 시·도 지도에는 목록에 보이는 행사마다 번호 핀을 찍고, 목록 행과 핀이 함께 강조됩니다.
// 서버 모드(NSU-229 PR 2): 목록은 행사 찾기 API(8건씩, nextCursor로 더 보기), 지도 숫자와 총 건수는 지역별 행사 수 API (계약 15)
//   서버는 좌표를 주지 않아(ADR event_management/09) 번호 핀은 체험 모드에만 있습니다.
// 체험 모드: 예시 행사(event-search-data.js)를 이 화면에서 걸러 보여 줍니다.
// 찾기 조건(NSU-229 PR 3b): 지도 위 조건 줄. 서버는 목록과 지역별 행사 수에 같은 조건을 보내고, 체험은 예시 행사를 같은 뜻으로 거름
//   지역 조건은 지도와 같은 값(province·district)이라 어느 쪽으로 골라도 맞춰짐
const EVENTS = publicEvents(DEMO_PUBLIC_EVENTS);
const IS_SERVER = Boolean(eventSearchApi);
// 목록은 처음 8건, '더 보기'를 누를 때마다 8건씩 더 보여 줌
const PAGE = 8;

// 지도·목록 칸 위쪽이 화면 위로 지나갔으면 그 위치로 올림
function scrollToLayout() {
  const layout = document.querySelector('.es-stage');
  if (!layout) return;
  const top = layout.getBoundingClientRect().top + window.scrollY - 16;
  if (window.scrollY > top) window.scrollTo({ top, behavior: 'instant' });
}

// 지도 핀으로 장소를 열었을 때 장소 제목이 화면 밖(좁은 화면에서 지도 아래)이면 보이게 내림
function revealPlace() {
  const title = document.getElementById('es-place-title');
  if (!title) return;
  const { top } = title.getBoundingClientRect();
  if (top < 0 || top > window.innerHeight - 80) {
    window.scrollTo({ top: top + window.scrollY - 16, behavior: 'instant' });
  }
}

// 시·군·구를 고른 뒤 목록이 짧아져 목록 제목이 화면 위로 사라졌으면 지도·목록 칸 위쪽으로 올림 (NSU-116 리뷰)
// 좁은 화면에서 제목이 지도 아래에 있을 때는 움직이지 않음 (지도의 핀과 강조로 결과를 바로 볼 수 있음)
function revealList() {
  const title = document.getElementById('es-list-title');
  if (title && title.getBoundingClientRect().top < 0) scrollToLayout();
}

const shortName = (code) => PROVINCES.find((p) => p.code === code)?.short ?? '';

// role: 로그인한 역할 'artist' | 'organizer' | null. 상세의 [지원하기] 칸이 씀 (NSU-265)
// onLogin: 로그인 화면으로, onMyPage(tab): 마이페이지 탭으로
export default function EventSearch({ notify, role = null, onLogin, onMyPage }) {
  // 고른 시·도 코드 ('' = 전국 지도)
  const [province, setProvince] = useState('');
  // 고른 시·군·구 코드 ('' = 시·도 전체)
  const [district, setDistrict] = useState('');
  // 장소를 보고 있는 행사 id (없으면 목록)
  const [placeId, setPlaceId] = useState(null);
  // 상세를 보고 있는지 (placeId 행사의 상세)
  const [showDetail, setShowDetail] = useState(false);
  // 목록에 보이는 행사 수
  const [visible, setVisible] = useState(PAGE);
  // 목록 행이나 지도 핀에 마우스를 올린 행사 id (서로 함께 강조)
  const [hot, setHot] = useState('');
  // 화면 낭독기에 알릴 문구 (시·군·구를 고르거나 풀면 바뀐 행사 수)
  const [announce, setAnnounce] = useState('');
  // 찾기 조건 (지역 제외, search-filters.js)
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const filtering = hasFilters(filters);
  // 체험 모드: 조건에 맞는 예시 행사
  const matched = useMemo(() => (IS_SERVER ? EVENTS : EVENTS.filter((e) => matchesFilters(e, filters))), [filters]);
  // 화면이 바뀐 뒤 포커스를 옮길 요소 id (그린 뒤 한 번 옮기고 비움)
  const focusId = useRef(null);
  // 장소·상세로 가기 전 스크롤 위치 (돌아오면 그 자리로)
  const listScroll = useRef(0);
  const placeScroll = useRef(0);

  useEffect(() => {
    if (!focusId.current) return;
    document.getElementById(focusId.current)?.focus({ preventScroll: true });
    focusId.current = null;
  });
  const setFocusId = (id) => {
    focusId.current = id;
  };

  // 서버 모드: 로그인했을 때만 부름 (두 API 모두 로그인이 필요, 계약 15 §1)
  const search = useEventSearch({ enabled: IS_SERVER && Boolean(role), regionCode: district || province, filters: filterParams(filters) });
  const regions = search.counts.regions;
  const countsReady = search.counts.status === 'ready';
  const list = IS_SERVER ? search.list.items : eventsIn(matched, province, district);
  // 목록에 보이는 행사 (서버는 받은 만큼, 체험은 visible건)
  const shown = IS_SERVER ? list : list.slice(0, visible);
  // 고른 지역의 행사 수 (서버는 지역별 행사 수에서. 목록과 따로 받아 다를 수 있어 받은 수보다 작게 보이지 않게)
  const total = IS_SERVER ? Math.max(countsReady ? countIn(regions, province, district) : 0, list.length) : list.length;
  // 장소·상세를 보고 있는 행사: 서버 모드는 받은 목록에서, 체험 모드는 예시 행사에서 찾음 (Codex 리뷰)
  const current = placeId ? ((IS_SERVER ? list : EVENTS).find((e) => e.id === placeId) ?? null) : null;
  const nationCounts = IS_SERVER ? provinceCounts(regions) : countMap(matched);
  const nationTotal = IS_SERVER ? countIn(regions) : matched.length;
  // 지역별 행사 수와 더 보기의 실패 안내 (목록과 같은 정책: 스위치 꺼짐·로그인 만료는 다시 시도 없음, CodeRabbit 리뷰)
  const countsError = IS_SERVER && search.counts.status === 'error' ? { ...searchErrorOf(search.counts.error), code: search.counts.error?.code } : null;
  // 스위치가 꺼졌으면 목록 자리가 이미 안내하므로 지도 머리에는 따로 쓰지 않음
  const countsNote = !countsError || countsError.code === 'EVENT_SEARCH_UNAVAILABLE' ? '' : countsError.retry ? '지역별 행사 수를 불러오지 못했어요.' : countsError.text;
  const moreFailure = IS_SERVER && search.list.more === 'error' ? { ...searchErrorOf(search.list.moreError), code: search.list.moreError?.code } : null;
  const loginAction = { label: '로그인하기', onClick: onLogin };
  const countsAction = !countsError
    ? null
    : countsError.retry
      ? { label: '다시 시도', onClick: search.retryCounts }
      : countsError.code === 'AUTHENTICATION_REQUIRED'
        ? loginAction
        : null;

  // [더 보기] 뒤 포커스를 옮길 새 첫 행의 자리 (서버 모드는 응답이 온 뒤에 옮김)
  // 받은 페이지에 새 행이 없으면(남은 행사가 그사이 빠짐) 목록 제목으로, 다시 시도할 수 없는 실패면 목록 제목으로 (CodeRabbit 리뷰)
  const moreFrom = useRef(null);
  const focusMoreRow = useEffectEvent(() => {
    if (moreFrom.current == null || search.list.more === 'loading') return;
    const first = list[moreFrom.current];
    const failed = search.list.more === 'error';
    moreFrom.current = null;
    if (first) document.getElementById(`es-row-${first.id}`)?.focus({ preventScroll: true });
    else if (!failed || !moreFailure?.retry) document.getElementById('es-list-title')?.focus({ preventScroll: true });
    // 다시 시도할 수 있는 실패는 [더 보기] 버튼에 포커스가 그대로 남음
  });
  useEffect(() => {
    focusMoreRow();
  }, [list.length, search.list.more]);
  const regionTitle = district
    ? `${shortName(province)} ${districtName(district)}`
    : province
      ? provinceName(province)
      : '전체 지역';
  // 조건을 고르면 목록 제목은 '조건에 맞는 행사' (지역은 조건 칩에 보임)
  const title = filtering ? '조건에 맞는 행사' : regionTitle;
  const regionText = district ? `${shortName(province)} ${districtName(district)}` : province ? shortName(province) : '';
  // 시·도 지도 데이터 (지도가 쓰는 것과 같은 데이터, 한 번만 받음). 핀 번호를 지도에 실제로 찍히는 행사에만 붙이려고 씀
  const { data: provinceMap } = useMapData(province || 'nation');
  const onMap = (e) => Boolean(provinceMap?.pieces.some((p) => p.code === String(e.regionCode)));
  // 시·도 지도의 번호 핀: 목록에 보이는 행사 중 지도에 핀을 찍을 수 있는 행사에 차례로 번호
  // (좌표가 없거나 지도 밖 섬 지역이면 번호 없이 '지도 위치 없음'. 지도를 아직 못 받았으면 번호를 붙이지 않음)
  const mapReady = Boolean(province && provinceMap);
  const markers = mapReady
    ? shown
        .filter((e) => venuePoint(e) && onMap(e))
        .map((e, i) => {
          const { day, when } = dateParts(e);
          return {
            id: e.id,
            n: i + 1,
            at: venuePoint(e),
            code: String(e.regionCode),
            title: e.name,
            when: `${day} ${when}`,
            venue: e.venue,
          };
        })
    : [];
  const pinNumbers = mapReady ? Object.fromEntries(markers.map((m) => [m.id, m.n])) : null;

  // 전국 지도·순위에서 시·도를 누름: 그 시·도 지도와 목록으로
  function openProvince(code) {
    moreFrom.current = null;
    setHot('');
    setProvince(code);
    setDistrict('');
    setPlaceId(null);
    setVisible(PAGE);
    setFocusId('es-list-title');
    requestAnimationFrame(scrollToLayout);
  }

  // 시·도 지도에서 시·군·구를 누름: 목록이 그 시·군·구 행사만. 한 번 더 누르면 풀림
  function pickDistrict(code) {
    const next = code === district ? '' : code;
    const name = next ? districtName(next) : provinceName(province);
    moreFrom.current = null;
    setHot('');
    setDistrict(next);
    // 포커스는 지도에 그대로 두고, 바뀐 결과는 화면 낭독기에 알림 (서버 모드는 지역별 행사 수를 아직 못 받았으면 수 없이)
    const count = IS_SERVER ? (countsReady ? countIn(regions, province, next) : null) : eventsIn(matched, province, next).length;
    setAnnounce(count == null ? `${name} 행사를 보여 줘요.` : `${name} 행사 ${count}건을 보여 줘요.`);
    setPlaceId(null);
    setVisible(PAGE);
    requestAnimationFrame(revealList);
  }

  function backToNation() {
    moreFrom.current = null;
    setHot('');
    setAnnounce('');
    setProvince('');
    setDistrict('');
    setPlaceId(null);
    setVisible(PAGE);
    setFocusId('es-map-title');
  }

  // 조건 줄의 지역 칸과 지역 칩의 ×: 지도와 같은 지역으로 (포커스는 조건 줄에 그대로)
  function chooseRegion(nextProvince, nextDistrict) {
    moreFrom.current = null;
    setHot('');
    setProvince(nextProvince);
    setDistrict(nextDistrict);
    setPlaceId(null);
    setVisible(PAGE);
    const name = nextDistrict ? districtName(nextDistrict) : nextProvince ? provinceName(nextProvince) : '전국';
    const count = IS_SERVER ? null : eventsIn(matched, nextProvince, nextDistrict).length;
    setAnnounce(count == null ? `${name} 행사를 보여 줘요.` : `${name} 행사 ${count}건을 보여 줘요.`);
  }

  // 조건을 바꿈: 목록을 처음부터 (서버는 목록과 지역별 행사 수를 다시 부름)
  function changeFilters(next) {
    moreFrom.current = null;
    setHot('');
    setFilters(next);
    setPlaceId(null);
    setVisible(PAGE);
    if (IS_SERVER) setAnnounce('조건에 맞는 행사를 다시 불러와요.');
    else {
      const count = eventsIn(EVENTS.filter((e) => matchesFilters(e, next)), province, district).length;
      setAnnounce(hasFilters(next) ? `조건에 맞는 행사 ${count}건을 보여 줘요.` : `행사 ${count}건을 보여 줘요.`);
    }
  }

  // [조건 지우기]: 지역까지 모든 조건을 지우고 전국으로 (Figma 6번)
  function clearFilters() {
    moreFrom.current = null;
    setHot('');
    setFilters(EMPTY_FILTERS);
    setProvince('');
    setDistrict('');
    setPlaceId(null);
    setVisible(PAGE);
    setAnnounce(IS_SERVER ? '조건을 모두 지웠어요. 전국 행사를 다시 불러와요.' : `조건을 모두 지웠어요. 전국 행사 ${EVENTS.length}건을 보여 줘요.`);
  }

  // 빈 목록의 [조건 지우기]: 조건을 지우고 조건 줄 첫 버튼으로
  function clearFiltersFromList() {
    clearFilters();
    setFocusId('es-filter-date');
  }

  // 목록 칩의 ✕와 '전체 보기': 시·군·구를 골랐으면 시·도 전체로, 아니면 전국으로
  function clearRegion() {
    if (district) {
      pickDistrict(district);
      setFocusId('es-list-title');
    } else backToNation();
  }

  // 더 보기: 새로 보인 첫 행으로 포커스 (서버 모드는 다음 페이지를 받은 뒤)
  function showMore() {
    if (IS_SERVER) {
      moreFrom.current = list.length;
      search.loadMore();
      return;
    }
    setFocusId(`es-row-${list[visible]?.id}`);
    setVisible(visible + PAGE);
  }

  // 목록 자리에 장소를 엶 (스크롤은 부르는 쪽에서)
  function showPlace(id) {
    // 장소를 보는 중에 다른 핀을 누르면 목록 스크롤 자리는 그대로 둠
    if (!placeId) listScroll.current = window.scrollY;
    setHot('');
    setPlaceId(id);
    setFocusId('es-place-title');
  }

  // 목록 행을 누름: 목록 아래쪽에서 눌렀으면 장소 패널이 보이게 지도·목록 칸 위쪽으로 올림
  function openPlace(id) {
    showPlace(id);
    requestAnimationFrame(scrollToLayout);
  }

  // 지도 핀을 누름: 지도 칸으로 올리지 않고, 장소 제목이 화면 밖일 때만 제목이 보이게 움직임
  // (두 열 화면에서 제목이 이미 보이면 스크롤 그대로, 좁은 화면에서 지도 아래에 열리면 내림)
  function openFromMap(id) {
    showPlace(id);
    requestAnimationFrame(() => requestAnimationFrame(revealPlace));
  }

  // 목록으로 돌아가면 누른 행과 스크롤 위치를 그대로
  function closePlace() {
    setFocusId(`es-row-${placeId}`);
    setPlaceId(null);
    requestAnimationFrame(() => window.scrollTo({ top: listScroll.current, behavior: 'instant' }));
  }

  function openDetail() {
    placeScroll.current = window.scrollY;
    setShowDetail(true);
    window.scrollTo({ top: 0, behavior: 'instant' });
    setFocusId('es-detail-title');
  }

  function closeDetail() {
    setShowDetail(false);
    setFocusId('es-place-title');
    // 화면이 그려진 뒤 원래 스크롤 위치로
    requestAnimationFrame(() => window.scrollTo({ top: placeScroll.current, behavior: 'instant' }));
  }

  // Esc: 한 단계 위로 (장소 → 목록, 시·군·구 → 시·도 전체, 시·도 → 전국)
  const onEscape = useEffectEvent((e) => {
    if (e.key !== 'Escape' || showDetail || e.defaultPrevented) return;
    if (placeId) closePlace();
    else if (district) clearRegion();
    else if (province) backToNation();
  });
  useEffect(() => {
    window.addEventListener('keydown', onEscape);
    return () => window.removeEventListener('keydown', onEscape);
  }, []);

  if (current && showDetail) {
    return (
      <div className="event-search">
        <EventDetail
          event={current}
          onBack={closeDetail}
          applySlot={
            // 서버 모드는 행사 찾기 API의 실제 행사라 지원할 수 있음. 체험 모드는 체험 섭외 창구로 (NSU-229)
            // 체험 모드의 예시 행사 ID를 서버 섭외 API에 보내지 않음
            offersApi.mode === 'server' && !IS_SERVER ? (
              <small>예시 행사라 지원할 수 없어요. 행사 관계자에게 받은 행사 주소로 들어와 지원해 주세요.</small>
            ) : (
              <ApplyPanel
                event={current}
                role={role}
                onMyPage={onMyPage}
                onLogin={onLogin}
                notify={notify}
              />
            )
          }
        />
      </div>
    );
  }

  // 서버 모드에서 목록 대신 보일 상태 (로그인 전, 불러오는 중, 실패)
  const listState = !IS_SERVER
    ? null
    : !role
      ? { kind: 'login' }
      : search.list.status === 'error'
        ? { kind: 'error', ...searchErrorOf(search.list.error), code: search.list.error?.code }
        : search.list.status !== 'ready'
          ? { kind: 'loading' }
          : null;

  const listArea = current ? (
    <EventPlacePanel
      event={current}
      backLabel={filtering ? `조건에 맞는 행사 ${total}건` : `${title} 행사 ${total}건`}
      onBack={closePlace}
      onOpenDetail={openDetail}
    />
  ) : listState ? (
    <section
      className="panel es-list es-list-state"
      aria-labelledby="es-list-title"
      aria-busy={listState.kind === 'loading' || undefined}
    >
      <div className="es-list-head">
        <h2
          id="es-list-title"
          tabIndex={-1}
        >
          {title}
        </h2>
      </div>
      {listState.kind === 'loading' && (
        <p
          className="es-list-note"
          role="status"
        >
          <SoundWave /> 행사를 불러오는 중…
        </p>
      )}
      {listState.kind === 'login' && (
        <div className="es-list-note">
          <p>로그인하면 행사를 찾을 수 있어요.</p>
          <button
            type="button"
            className="secondary"
            onClick={onLogin}
          >
            로그인하기
          </button>
        </div>
      )}
      {listState.kind === 'error' && (
        <div
          className="es-list-note"
          role="alert"
        >
          <p>{listState.text}</p>
          {listState.retry && (
            <button
              type="button"
              className="secondary"
              onClick={search.retry}
            >
              다시 시도
            </button>
          )}
          {listState.code === 'AUTHENTICATION_REQUIRED' && (
            <button
              type="button"
              className="secondary"
              onClick={onLogin}
            >
              로그인하기
            </button>
          )}
        </div>
      )}
    </section>
  ) : (
    <EventList
      title={title}
      events={shown}
      total={total}
      onMore={showMore}
      hasMore={IS_SERVER ? Boolean(search.list.nextCursor) && (!moreFailure || moreFailure.retry) : null}
      moreBusy={IS_SERVER && search.list.more === 'loading'}
      moreError={!moreFailure ? '' : moreFailure.retry ? '행사를 더 불러오지 못했어요. 다시 눌러 주세요.' : moreFailure.text}
      moreAction={moreFailure?.code === 'AUTHENTICATION_REQUIRED' ? loginAction : null}
      filtered={filtering}
      onClearFilters={clearFiltersFromList}
      clearLabel={district ? `${shortName(province)} 전체 보기` : '전체 지역 보기'}
      onClearRegion={clearRegion}
      onOpen={openPlace}
      pinNumbers={pinNumbers}
      hotId={hot}
      onHot={setHot}
    />
  );

  return (
    <div className="event-search">
      <PageHeading
        eyebrow="FIND YOUR STAGE"
        title="행사 찾기"
        description="공개된 행사를 지역별로 모아 보여 줘요. 지도에서 지역을 누르면 그 안으로 들어가고, 행사를 누르면 장소와 상세 내용을 볼 수 있어요."
      />
      <p
        className="es-sr-only"
        aria-live="polite"
      >
        {announce}
      </p>
      <SearchFilters
        filters={filters}
        onChange={changeFilters}
        province={province}
        district={district}
        onRegion={chooseRegion}
        regionText={regionText}
        onClearAll={clearFilters}
      />

      {province ? (
        <>
          <div className="es-crumbs">
            <button
              type="button"
              className="secondary es-crumbs-back"
              onClick={backToNation}
            >
              <Icon
                name="chevron-left"
                size={16}
              />
              전국 보기
            </button>
            <nav aria-label="지금 보는 지역">
              <ol>
                <li>전국</li>
                <li aria-current={district ? undefined : 'page'}>{provinceName(province)}</li>
                {district && <li aria-current="page">{districtName(district)}</li>}
              </ol>
            </nav>
            <small>Esc로 한 단계 돌아가요</small>
          </div>
          <div className="es-stage es-zoom">
            <section
              className="panel es-map-card"
              aria-labelledby="es-map-title"
            >
              <div className="es-map-head">
                <h2
                  id="es-map-title"
                  tabIndex={-1}
                >
                  {provinceName(province)}
                </h2>
                <p>
                  {countsNote || '시·군·구를 누르면 그 지역 행사만, 번호 핀을 누르면 그 행사 장소를 보여요'}
                  {countsNote && countsAction && (
                    <button
                      type="button"
                      className="text-button es-counts-retry"
                      onClick={countsAction.onClick}
                    >
                      {countsAction.label}
                    </button>
                  )}
                </p>
              </div>
              <RegionMap
                level={province}
                counts={IS_SERVER ? districtCounts(regions, province) : countMap(matched, province)}
                selected={district}
                onSelect={pickDistrict}
                markers={markers}
                hotMarker={hot}
                pickedMarker={placeId ?? ''}
                onMarkerEnter={setHot}
                onMarker={openFromMap}
              />
              <MapSource className="es-map-source" />
            </section>
            {listArea}
          </div>
        </>
      ) : (
        <div className="es-stage es-zoom">
          <section
            className="panel es-map-card is-nation"
            aria-labelledby="es-map-title"
          >
            <div className="es-map-head">
              <h2
                id="es-map-title"
                tabIndex={-1}
              >
                지역별 행사
              </h2>
              <p>
                {IS_SERVER ? (countsError ? countsNote : countsReady ? `행사 ${nationTotal}건` : '') : `공개 행사 ${nationTotal}건`}
                {/* 지역별 행사 수만 실패했을 때도 다시 받거나 다시 로그인할 수 있게 (목록과 따로, Codex·CodeRabbit 리뷰) */}
                {countsNote && countsAction && (
                  <button
                    type="button"
                    className="text-button es-counts-retry"
                    onClick={countsAction.onClick}
                  >
                    {countsAction.label}
                  </button>
                )}
              </p>
            </div>
            <RegionMap
              level="nation"
              counts={nationCounts}
              onSelect={openProvince}
            />
            <MapSource className="es-map-source" />
          </section>
          {listArea}
        </div>
      )}
      {!IS_SERVER && <p className="es-source">행사는 화면 확인용 예시예요. 행사 관계자가 공개로 등록한 행사가 여기에 보이게 될 거예요.</p>}
    </div>
  );
}
