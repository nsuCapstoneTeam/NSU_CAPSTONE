# 할래말래 코드 안내

## 화면에서 코드를 찾는 방법

| 바꾸려는 부분 | 파일 / 함수 |
| --- | --- |
| 앱 시작 | `src/main.jsx` |
| 메뉴, 로고, 화면 전환, 테마, 전체 상태 | `src/app.jsx` → `App` |
| 주 메뉴와 지금 메뉴를 비추는 스포트라이트 | `src/components/common/main-nav.jsx`, `main-nav.css` |
| 화면별 나눠 불러오기 (`app.jsx`의 `lazy`), 불러오는 동안·실패했을 때 표시 | `src/components/common/page-loading.jsx`, `page-load-boundary.jsx` |
| 화면 주소·브라우저 뒤로 가기 (페이지 키 ↔ 주소, 탭 제목) | `src/routes.js`, `app.jsx`의 `navigate()`·`popstate` |
| 홈 소개와 이용 순서 | `src/features/home/home-page.jsx` |
| 홈 첫 화면 제목, 무대 조명, 무대 뒤 유리 CD (사진 4장 회전) | `src/features/home/components/track-home.jsx`, `stage-lights.jsx`, `glass-cd.jsx`, `glass-cd.css` |
| 홈 02 구간: 기능 탭 3개와 사선 사진 (세 조각 움직임, 탭 내용, 키보드 이동) | `src/features/home/components/track-intro.jsx`, `track-intro.css`, `src/features/home/intro-features.js`, `intro-wave.js`(사선 위 음파 막대) |
| 홈 CLAP 설명·경량 시각 요소·비교 그래픽 | `src/features/home/components/` |
| 로그인 화면(아티스트·행사 관계자) | `src/features/auth/components/artist-login.jsx`, `organizer-login.jsx` |
| 이메일·비밀번호 로그인 폼 (두 역할 공통: 빈 칸·형식 확인, 오류 표시, 로딩) | `src/features/auth/components/email-login-form.jsx` |
| 로그인 세션 (로그인·로그아웃, 토큰 보관·만료, 역할 이름 맞추기, 로그인 뒤 갈 화면) | `src/features/auth/auth-session.js`, `use-auth-session.js` |
| 로그인 CD 화면 틀(CD·네온 링·라벨)과 역할 전환 버튼 | `src/features/auth/components/cd-login-stage.jsx`, `cd-login.css`, `role-switch.jsx`, `cd-login-motion.js` |
| 로그인 애니메이션(등장·흔들림·로딩·버튼 반응) | `src/features/auth/components/login-motion.css` |
| 회원가입 역할 선택 | `src/features/auth/components/signup-role-select.jsx` |
| 역할별 회원가입·가입 완료·접근 안내 | `src/features/auth/pages/` |
| 회원가입 공통 부품 (인증 칸·빠진 항목 카드·필수 표시) | `src/features/auth/components/signup-fields.jsx` |
| 행사 조건 입력과 추천 결과 | `src/features/matching/matching-page.jsx` |
| 매칭 계산·샘플 데이터 | `src/features/matching/matching.js` |
| 추천 결과 목록·곡 듣기 CD 카드·추천 이유 슬라이드 | `src/features/matching/components/song-result-list.jsx`와 같은 폴더의 `song-row.jsx`, `listen-card.jsx`, `reason-slider.jsx` |
| 추천 결과 체험 데이터·원하는 템포 비교 | `src/features/matching/song-results.js` |
| 추천 곡 재생기 (한 번에 한 곡, 박자 소리) | `src/features/matching/use-song-player.js` |
| 역할별 프로필·일정·관심 목록 | `src/features/my-page/my-page.jsx` |
| 내 행사 등록·수정·삭제 화면 (행사 관계자) | `src/features/my-page/components/events-tab.jsx`, `event-form.jsx` |
| 행사 API 연결 (서버·체험 모드, 오류 안내, 등록 키, 목록 훅, 코드 ↔ 이름) | `src/features/events/events-api.js`, `registration-key.js`, `use-my-events.js`, `event-api-mapper.js`, `event-codes.js` |
| 소리 막대 로딩 표시 | `src/components/common/sound-wave.jsx` |
| 외부 계정(YouTube·Spotify) 연결, 작업물 고르기 | `src/features/external-accounts/external-accounts-panel.jsx`(마이페이지 작업물 메뉴), `use-external-accounts.js`, `external-accounts-api.js` |
| 외부 링크 표시(링크 목록·출처 표기) | `src/features/external-accounts/external-links.jsx`, 주소 거르기 `safe-link.js` |
| 외부 계정 OAuth 콜백으로 돌아온 값 처리 | `src/features/external-accounts/startup-link.js`, `startup-connection.js` |
| 확인 배지 색·목록 규칙 | `src/features/my-page/verification-badge.js`, `components/verified-badge.jsx` |
| 게시글 작성·검색·수정·삭제 | `src/features/board/board-page.jsx` |
| 행사 찾기: 지역 지도 → 목록 → 장소 → 상세 | `src/features/event-search/event-search-page.jsx`와 `components/` |
| 행사 찾기 지도 (2.5D SVG, 시·도 → 시·군·구, 행사 번호 핀) | `src/features/event-search/map/region-map.jsx`, 계산은 `map-geometry.js`, 데이터 불러오기는 `map-loaders.js` |
| 장소 보기의 작은 지도 (시·군·구 확대 + 공연장 핀) | `src/features/event-search/map/place-mini-map.jsx`, 좌표 읽기는 `event-search.js`의 `venuePoint` |
| 지도 경계 데이터 만들기 | `scripts/build-region-map.mjs` → `src/features/event-search/map/map-data/` |
| 행사 찾기 예시 행사·핀 자리·지역별 세기 | `src/features/event-search/event-search-data.js`, `event-search.js` |
| 공통 아이콘·제목·선택 상자·태그 | `src/components/common/` 아래 각각의 JSX 파일 |
| 전체 색상·레이아웃·다크 모드 | `src/app.css` |
| 샘플 후보, 필수 조건, 점수, 추천 이유 | `src/features/matching/matching.js` |
| 매칭 로직 테스트 | `src/features/matching/matching.test.js` |
| 초기 체험 프로필과 게시글 | `src/data/demo-data.js` |
| React 상태와 브라우저 저장 연결 | `src/hooks/use-stored-state.js` |
| 허용된 체험 데이터만 읽고 쓰는 저장 모듈 | `src/storage/local-demo-store.js` |

기능별 코드는 `src/features` 폴더에서 확인하세요. 각 기능 폴더 안에 화면, 전용 컴포넌트, 스타일을 함께 둡니다. `app.jsx`는 화면 전환·공유 상태·공통 헤더와 푸터를 담당하고, 여러 기능에서 함께 쓰는 아이콘과 입력 컴포넌트만 `src/components/common`에 둡니다.

## 실행 흐름

`index.html` → `src/main.jsx` → `App` → 선택한 화면

행사 설명으로 찾기: `Matching` → `validateEvent` → `buildSongResults`(체험 결과) → `SongResultList` → `SongRow`(추천 이유 슬라이드·곡 듣기 카드). `matching.js`의 조건 점수(`matchArtists`)는 이전 계약 기준이라 화면에서는 쓰지 않습니다(NSU-90 API 연결 때 정리).

저장: `App` → `useStoredState` → `local-demo-store` → 브라우저 localStorage.

로그인 역할 전환: `RoleSwitch`('회원 가입' 위 'Event Partner Login' / 'Artist Login' 버튼) 클릭 → 라벨이 동전처럼 반쯤 뒤집힘(`useCoinFlip`, `cd-login-motion.js`) → `onChangeRole` → `App`이 `artist-login` ↔ `organizer-login` 전환 → 새 화면에서 나머지 반을 뒤집으며 들어옴. 움직임 줄이기 설정이면 뒤집는 대신 짧게 흐려졌다 나타납니다.

현재 CLAP·본인인증·서버 저장은 연결 전입니다. 점수는 샘플 조건 계산이며, 파일 정리는 계산식이나 저장 키를 변경하지 않습니다. Three.js는 초기 화면 용량을 줄이기 위해 제거했고 CLAP 영역은 CSS 기반으로 표시합니다.

## 이름 규칙

사용자 정의 파일과 폴더 이름은 소문자와 대시를 사용하고, 이름만으로 역할을 알 수 있게 작성합니다. React 컴포넌트와 훅의 코드 식별자는 React·JavaScript 관례를 유지합니다.

| 대상 | 규칙 | 예 |
| --- | --- | --- |
| 사용자 정의 파일·폴더 | lowercase kebab-case | `cd-login-stage.jsx`, `cd-login.css` |
| React 컴포넌트 식별자 | PascalCase | `CdLoginStage`, `ArtistLogin` |
| React 훅 파일 / 식별자 | kebab-case / use + camelCase | `use-stored-state.js` / `useStoredState` |
| 설정·도구 표준 파일 | 도구가 요구하는 이름 유지 | `README.md`, `package.json`, `vite.config.js` |
| 변수·함수 | camelCase | `matchArtists`, `toggleSaved` |
| 상수 | UPPER_SNAKE_CASE | `DEFAULT_EVENT` |
| 테스트 | 대상 이름 + .test.js | `matching.test.js` |
| 브랜치 | Linear Issue의 git branch name 권장 (팀 확정은 `docs/협업-가이드`) | `loveace199/nsu-38-아티스트-필수-가입-화면-구현` |
| 커밋 | 종류(범위): 설명 | `refactor(frontend): 역할별 파일 구조 정리` |

커밋 종류: `feat` 기능 추가, `fix` 오류 수정, `refactor` 동작 유지 구조 개선, `docs` 문서, `test` 테스트, `style` 코드 서식, `chore` 기타 관리. 화면 디자인 변경은 성격에 따라 feat 또는 fix를 사용합니다.

커밋 메시지 예: `feat(auth): 로그인 역할 전환 CD 추가`, `docs(frontend): README 정리`.

## 경로 변경표

| 이전 | 이후 |
| --- | --- |
| 홈 관련 파일 | `src/features/home/` |
| 로그인·회원가입 관련 파일 | `src/features/auth/` |
| 매칭 관련 파일 | `src/features/matching/` |
| `src/matching.js`, `src/matching.test.js` | `src/features/matching/` 아래 같은 이름 |
| `src/data.js` | `src/data/demo-data.js` |
| `src/useStoredState.js` | `src/hooks/use-stored-state.js` |
| `src/localDemoStore.js` | `src/storage/local-demo-store.js` |

사용하지 않던 `src/index.css`, `src/theme.css`, 이전 이름의 `ArtistSignUpPage.jsx`·`OrganizerSignUpPage.jsx`는 삭제했습니다. 확정 로고는 `src/assets/hallaemallae-logo.png`에서 관리합니다.

## 확인 명령

프로젝트 루트에서 실행합니다.

```sh
node --test src/features/matching/matching.test.js
npm run lint
npm run build
```

