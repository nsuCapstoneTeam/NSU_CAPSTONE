// 홈 03 구간(NSU-188)의 턴테이블 장면. Figma '홈 로드맵 + 03 스크롤' 03 장면 0~5와 같은 값입니다.
// 무대는 1440×900이고, 턴테이블 그림(500×700)은 무대의 (MACHINE_X, MACHINE_Y)에 놓습니다.
// 장면마다 부품을 위로 띄우고(lift), 카메라를 한 점(focus)으로 다가가 확대(zoom)합니다.

export const STAGE_WIDTH = 1440;
export const STAGE_HEIGHT = 900;
export const MACHINE_X = 760;
export const MACHINE_Y = 60;
export const MACHINE_WIDTH = 500;
export const MACHINE_HEIGHT = 700;

// 카메라가 초점을 맞춘 점이 놓일 화면 위치 (무대 좌표)
export const CAMERA_TARGET = [1010, 450];

// 부품 이름 (아래에서 위 순서)
export const PARTS = ['base', 'plate', 'arm', 'platter', 'record'];

// 부품을 다 띄웠을 때 올라가는 높이 (턴테이블 그림 좌표, px). Figma 생성기 값
export const LIFT_PX = {
  base: 0,
  plate: 94.57,
  arm: 189.14,
  platter: 283.7,
  record: 378.27,
};

// 부품 가운데 (턴테이블 그림 좌표, 띄우기 전)
export const PART_CENTERS = {
  record: [240, 474],
  platter: [240, 482],
  arm: [372, 470],
  plate: [250, 515],
  base: [250, 531],
};

const round1 = (v) => Math.round(v * 10) / 10;

// 유리 CD 윗면 좌표계. 원판 위 점 (x, y)를 턴테이블 그림 좌표로 바꾸는 SVG matrix(a b c d e f)
// Figma 생성기의 레코드판 윗면 값 (원판 반지름 42, 가운데 라벨 반지름 14)
export const CD_PLANE = [1.679, 0.839, -1.679, 0.839, 239.93, 473.94];
export const CD_RADIUS = 42;
export const CD_LABEL_RADIUS = 14;

// 플래터 윗면 좌표계 (CD_PLANE과 같은 기울기, 원점은 플래터 가운데). Figma 생성기 값
export const PLATTER_PLANE = [1.679, 0.839, -1.679, 0.839, 239.93, 477.64];

// 무대 바닥 좌표계. 바닥 위 점 (x, y)를 턴테이블 그림 좌표로 바꾸는 SVG matrix
// CD_PLANE과 같은 기울기이고, 원점은 바닥판 가운데 바로 아래 바닥
export const FLOOR_PLANE = [1.679, 0.839, -1.679, 0.839, 250, 551.6];

// 무대 바닥 격자 경로: 가운데에서 -half~half 범위를 step 간격으로 (바닥 좌표)
export function floorGridPath(half = 260, step = 13) {
  const parts = [];
  for (let k = -half; k <= half; k += step) {
    parts.push(`M${k} ${-half}L${k} ${half}M${-half} ${k}L${half} ${k}`);
  }
  return parts.join('');
}

// 누운 유리 CD를 정면 원으로 세울 때 세로로 늘리는 배율.
// CD_PLANE의 두 축은 좌우로 대칭이라 윗면이 화면과 나란한 타원이고, 가로·세로 반지름의 비가 이 값임
export const CD_UPRIGHT_SCALE = CD_PLANE[0] / CD_PLANE[1];

// 정면으로 선 유리 CD의 반지름 (턴테이블 그림 좌표, 카메라 확대 전). 원판 반지름이 CD_PLANE 가로축 길이만큼 늘어남
export const CD_FACE_RADIUS = CD_RADIUS * Math.hypot(CD_PLANE[0], CD_PLANE[2]);

// 음악 유사도 장면: 선 CD를 무대 배경처럼 크게 키워 계기판으로 씀 (Figma '홈 03 음악 유사도 그림 시안' 제안 2)
// CD 가운데가 무대의 DIAL_CENTER에 오고, 화면에서 반지름이 DIAL_CD_RADIUS가 되도록 카메라를 당김.
// 계기판 그림(similarity-dial.js)은 같은 자리에 겹쳐 그림
export const DIAL_CENTER = [792, 651];
export const DIAL_CD_RADIUS = 600;

// 유리 CD 위 원형 파형: 라벨 바깥(CD_WAVE_INNER)에서 시작하는 막대 count개 (원판 좌표)
// 곡 1분 하이라이트를 떠올리게 하는 그림이며 실제 음원 값은 아님
export const CD_WAVE_INNER = 15.5;
export const CD_WAVE_MAX = 22;
// 막대 색은 CD 유리 무늬 색을 둥글게 돌아가며 씀 (WAVE_COLORS개 색, 마지막 색 다음은 첫 색).
// 막대마다 이웃한 두 색(from, to)과 섞는 비율(mix, to 쪽 %)을 줌. 실제 색 값은 track-matching.css의 --wave-0 ~
export const WAVE_COLORS = 5;
export function waveColor(t) {
  const s = (((t % 1) + 1) % 1) * WAVE_COLORS;
  const from = Math.floor(s) % WAVE_COLORS;
  return { from, to: (from + 1) % WAVE_COLORS, mix: Math.round((s - Math.floor(s)) * 100) };
}

export function cdWaveBars(count = 96) {
  return Array.from({ length: count }, (_, i) => {
    const t = i / count;
    const swell = 0.55 + 0.45 * Math.sin(t * Math.PI * 6 + 1) ** 2;
    const grain = Math.abs(Math.sin(i * 1.7) * Math.cos(i * 0.37));
    return {
      angle: round1(t * 360),
      length: round1(CD_WAVE_MAX * (0.18 + 0.82 * swell * grain)),
      color: waveColor(t),
    };
  });
}

// 장면 6개. 위 부품부터 하나씩 띄워 열어 봄: 유리 CD(음악 유사도) → 플래터(고른 음악 조건) → 톤암(순위)
// → 바닥판과 윗판을 합친 몸체(필수 조건, 띄우지 않고 홀로그램을 켬, NSU-271) → 다시 조립(추천 결과). 순위에 쓰는 정보만 보여 줌 (서버 협의 012, 016)
// lift: 띄울 부품, focus: 카메라 초점(부품 이름, 'plates', 또는 무대 좌표), zoom: 확대 배율
// anchor: 초점이 놓일 무대 자리 (없으면 CAMERA_TARGET)
// on: 강조할 부품, tags: 화면에 붙는 짧은 표시 [글, x, y] (무대 좌표)
// upright: 정면으로 세워 보여 줄 부품 (유리 CD 장면의 레코드판)
export const SCENES = [
  { key: 'intro', lift: [], focus: [1010, 580], zoom: 1.15, on: [], tags: [] },
  {
    key: 'similarity',
    lift: ['record'],
    focus: 'record',
    zoom: DIAL_CD_RADIUS / CD_FACE_RADIUS,
    anchor: DIAL_CENTER,
    on: ['record'],
    upright: ['record'],
    tags: [],
  },
  {
    key: 'music',
    lift: ['record', 'platter'],
    focus: 'platter',
    zoom: 2.1,
    on: ['platter'],
    tags: [],
  },
  // 순위: Figma '홈 03 순위 지진계'와 같은 카메라(3.5배). 톤암 그림 좌표 → 무대 좌표가 rank-arm.js ART_MATRIX와 같아지도록
  // 띄운 톤암 가운데(초점)를 RANK_ANCHOR에 둠. 그 위에 톤암이 순위 그래프를 그림 (rank-arm.jsx)
  {
    key: 'ranking',
    lift: ['record', 'platter', 'arm'],
    focus: 'arm',
    zoom: 3.5,
    anchor: [767.75, 164.01],
    on: ['arm'],
    tags: [],
  },
  {
    key: 'conditions',
    // 바닥판(plate)과 받침(base)은 합친 채로 둠. 위 부품만 띄워 둔 채 바닥판 홈에서 홀로그램이 켜짐 (NSU-271)
    lift: ['record', 'platter', 'arm'],
    focus: 'plates',
    zoom: 1.55,
    on: ['plate', 'base'],
    // '조건 n개 모두 통과'는 바닥판 홀로그램이 보여 줌 (NSU-271)
    tags: [],
  },
  { key: 'results', lift: [], focus: [1010, 580], zoom: 1.3, on: [], tags: [] },
];

// 부품이 띄워졌을 때 무대에서의 가운데
export function partCenter(part, lifted) {
  const [x, y] = PART_CENTERS[part];
  return [MACHINE_X + x, MACHINE_Y + y - (lifted ? LIFT_PX[part] : 0)];
}

// 장면에서 부품이 올라간 높이 (px)
export function partLift(scene, part) {
  return scene.lift.includes(part) ? LIFT_PX[part] : 0;
}

// 장면의 카메라 초점 (무대 좌표)
export function sceneFocus(scene) {
  if (Array.isArray(scene.focus)) return scene.focus;
  if (scene.focus === 'plates') {
    const [ax, ay] = partCenter('plate', scene.lift.includes('plate'));
    const [bx, by] = partCenter('base', false);
    return [(ax + bx) / 2, (ay + by) / 2];
  }
  return partCenter(scene.focus, scene.lift.includes(scene.focus));
}

// 카메라 이동: 무대를 (x, y)만큼 옮기고 zoom배 확대하면 초점이 anchor(없으면 CAMERA_TARGET)에 옴 (transform-origin 0 0)
export function cameraTransform(scene) {
  const [fx, fy] = sceneFocus(scene);
  const [tx, ty] = scene.anchor ?? CAMERA_TARGET;
  return { x: round1(tx - fx * scene.zoom), y: round1(ty - fy * scene.zoom), zoom: scene.zoom };
}

// 카메라가 움직이는 시간(ms). 음악 유사도 장면은 CD를 6배쯤 키우므로, 들어가고 나올 때 천천히 점점 커지고 작아지게 함
export const CAMERA_MS = 900;
export const DIAL_CAMERA_MS = 2600;
export function cameraDuration(from, to) {
  return from?.key === 'similarity' || to?.key === 'similarity' ? DIAL_CAMERA_MS : CAMERA_MS;
}

// 톤암을 그릴 층: 플래터가 떠 있으면 플래터 아래(low), 레코드판만 떠 있으면 플래터와 레코드판 사이(mid), 아니면 맨 위(top)
export function armLayer(scene) {
  if (scene.lift.includes('platter')) return 'low';
  if (scene.lift.includes('record')) return 'mid';
  return 'top';
}

// 장면에서 정면으로 세울 부품인지
export function isUpright(scene, part) {
  return Boolean(scene.upright?.includes(part));
}

// 장면에서 흐리게 할 부품: 강조할 부품이 있으면 나머지
export function isDimmed(scene, part) {
  return scene.on.length > 0 && !scene.on.includes(part);
}

// 무대 조건판: 글 블록 오른쪽 남는 자리를 거의 채우도록 크게. 600px 기준으로 그리고 넓은 화면에서는 배율만 키움(최대 1.4배)
// 자리가 600px보다 좁으면 배율을 줄이지 않고(글자 12px 이상 유지) 판 너비만 줄임(최소 420px)
// 글 블록 오른쪽 끝 = 8vw + min(500px, 40vw) (track-matching.css .tt-step). 좌우 56px, 위아래 60px씩 비움
const BOARD_W = 600;
const BOARD_MIN_W = 420;
const BOARD_H = 480;
const BOARD_GAP = 56;
export function boardPlace(view) {
  if (!view) return { '--board-x': '70%', '--board-w': `${BOARD_W}px`, '--board-scale': 1 };
  const textRight = view.width * 0.08 + Math.min(500, view.width * 0.4);
  const room = view.width - textRight - BOARD_GAP * 2;
  const width = Math.round(Math.max(BOARD_MIN_W, Math.min(BOARD_W, room)));
  const scale = Math.min(1.4, Math.max(1, Math.min(room / BOARD_W, (view.height - 120) / BOARD_H)));
  return {
    '--board-x': `${Math.round(textRight + BOARD_GAP + room / 2)}px`,
    '--board-w': `${width}px`,
    '--board-scale': scale.toFixed(3),
  };
}

// 플래터 윗면 타원의 크기 (턴테이블 그림 좌표). platter 그림의 바깥 타원
const PLATTER_ART_W = 228;
// 조건판(가로가 긴 사각형)을 플래터 타원 비율로 접을 때 세로 배율 = 가로 배율 × 이 값
const FOLD_FLATTEN = 0.68;
// 조건판이 접혀 숨어 있을 자리: 지금 장면에서 플래터가 화면에 보이는 자리와 크기
// 고른 음악 조건 장면을 떠날 때 판이 그 장면의 플래터 자리로 접혀 들어가고, 들어올 때 거기서 펴져 나옴
// 음악 유사도 장면은 카메라가 CD를 크게 키워 플래터가 화면 밖이라 기본 자리(판 가운데)로 둠
// view: 화면 크기, fit: 무대 배율, place: boardPlace 결과, shift: 그 장면에서 카메라를 옆으로 옮긴 거리(무대 px, stageCropX)
export function boardFold(scene, view, fit, place, shift = 0) {
  if (!view || !fit || scene.key === 'music' || scene.key === 'similarity') return {};
  const camera = cameraTransform(scene);
  const [px, py] = partCenter('platter', scene.lift.includes('platter'));
  const sx = camera.x + shift + px * camera.zoom;
  const sy = camera.y + py * camera.zoom;
  const x = view.width / 2 + (sx - STAGE_WIDTH / 2) * fit;
  const y = view.height / 2 + (sy - STAGE_HEIGHT / 2) * fit;
  const width = parseFloat(place['--board-w']) || BOARD_W;
  const left = parseFloat(place['--board-x']);
  const scale = (PLATTER_ART_W * camera.zoom * fit) / width;
  return {
    '--fold-dx': `${Math.round(x - left)}px`,
    '--fold-dy': `${Math.round(y - view.height / 2)}px`,
    '--fold-sx': scale.toFixed(3),
    '--fold-sy': (scale * FOLD_FLATTEN).toFixed(3),
  };
}

// 무대(1440×900)를 화면을 덮도록 키웠을 때 왼쪽(오른쪽도 같음)이 잘리는 폭 (무대 px). 잘리지 않으면 0
// fit: 무대 배율, view: 화면 크기
export function stageCropX(fit, view) {
  if (!fit || !view) return 0;
  return Math.max(0, Math.round(((STAGE_WIDTH * fit - view.width) / 2 / fit) * 10) / 10);
}
