// 곡 저작권 등록 정보 제출의 문구와 판단 규칙 (계약 docs/api/04_music.md §3, NSU-199)
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/music-copyright/copyright-rules.test.js)
import { formatWait } from '../auth/api/auth-api.js';

export const REGISTRATION_NUMBER_MAX = 30; // 앞뒤 공백을 지운 뒤 (계약 §3.1)
export const CERTIFICATE_MAX_BYTES = 5 * 1024 * 1024; // 5MiB = 5,242,880바이트
// 파일 확장자로 미리 거른다. 최종 판정은 서버가 파일 내용으로 한다
const CERTIFICATE_TYPES = ['application/pdf', 'image/jpeg', 'image/png'];
const CERTIFICATE_EXTENSIONS = /\.(pdf|jpe?g|png)$/i;
export const CERTIFICATE_ACCEPT = '.pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png';

// 등록번호 확인. 문제가 없으면 ''
export function registrationNumberProblem(value) {
  const trimmed = String(value ?? '').trim();
  if (!trimmed) return '등록번호를 적어 주세요.';
  if ([...trimmed].length > REGISTRATION_NUMBER_MAX) return `등록번호는 ${REGISTRATION_NUMBER_MAX}자까지 적을 수 있어요.`;
  return '';
}

// 등록증 파일 확인. 문제가 없으면 ''
export function certificateProblem(file) {
  if (!file) return '등록증 파일을 골라 주세요.';
  const known = CERTIFICATE_TYPES.includes(file.type) || CERTIFICATE_EXTENSIONS.test(file.name ?? '');
  if (!known) return '등록증은 PDF, JPEG, PNG 파일만 낼 수 있어요.';
  if (file.size > CERTIFICATE_MAX_BYTES) return '등록증은 5MB 이하여야 해요.';
  return '';
}

export function formProblems({ registrationNumber, certificate }) {
  return [registrationNumberProblem(registrationNumber), certificateProblem(certificate)].filter(Boolean);
}

// 요청 본문 (계약 §3.1): registrationNumber(문자열), certificate(파일)
export function toFormData({ registrationNumber, certificate }, FormDataImpl = FormData) {
  const body = new FormDataImpl();
  body.append('registrationNumber', String(registrationNumber ?? '').trim());
  body.append('certificate', certificate);
  return body;
}

// 대조를 통과한 등록부 이름. 모르는 값은 이름 없이 일치만 알린다 (계약 §1.1 registrySource)
const REGISTRY_NAMES = {
  DEMO: '시연용 가상 등록부',
  COPYRIGHT_COMMISSION: '한국저작권위원회 등록부',
};
export function matchTitle(song) {
  const name = Object.hasOwn(REGISTRY_NAMES, song?.registrySource ?? '') ? REGISTRY_NAMES[song.registrySource] : '저작권 등록부';
  return `${name}와 일치`;
}
// 일치가 무엇을 뜻하는지 (계약 §3.2 "대조가 확인하는 범위"). "저작권 검증 완료"로 쓰지 않는다
export const MATCH_SCOPE =
  '등록번호, 저작물 분류, 곡 제목, 저작자 이름이 등록부와 같은지 비교한 결과예요. 실제 저작권 등록이나 올린 음원이 그 저작물인지 확인한 것은 아니에요.';
// 체험판 결과: 체험판에는 본인확인 이름이 없어 등록번호와 곡 제목만 비교한다
export const DEMO_MATCH_SCOPE =
  '체험판은 등록번호와 곡 제목만 비교했어요. 실제 서버는 저작물 분류와 본인확인 이름도 함께 비교해요. 실제 저작권 등록이나 올린 음원이 그 저작물인지 확인한 것은 아니에요.';
export const DEMO_SCOPE = '시연용 가상 등록부는 팀이 만든 예시 등록부예요. 실제 한국저작권위원회와 대조하지 않았어요.';

// 주소의 곡을 내 곡 목록에서 찾는다 (계약 §1.2 "주소에 musicId가 있는 화면은 이 목록에서 그 곡을 찾는다")
export const findSong = (items, musicId) => (Array.isArray(items) ? (items.find((s) => s.musicId === musicId) ?? null) : null);

// 실패 → 화면 안내 { kind, message }
//   kind: 'mismatch'(대조 불일치 결과) · 'identity'(본인확인 안내) · 'wait'(Retry-After 뒤) · 'retry'(사용자가 다시 냄) · 'login' · 'stop'
const ERRORS = {
  // 결과 칸에 "등록부와 맞지 않아요" 제목과 함께 보인다
  COPYRIGHT_REGISTRATION_MISMATCH: [
    'mismatch',
    '등록번호, 이 곡의 제목, 실명 본인확인 이름이 등록부의 번호, 제호, 저작자·권리자 이름과 같은지 확인해 주세요.',
  ],
  IDENTITY_VERIFICATION_REQUIRED: ['identity', '저작권 등록 정보는 실명 본인확인을 마친 아티스트만 낼 수 있어요. 마이페이지 프로필 메뉴의 검증 현황에서 먼저 받아 주세요.'],
  IDENTITY_NAME_UNAVAILABLE: [
    'stop',
    '테스트 채널로 받은 본인확인에는 이름이 없어 등록부와 대조할 수 없어요. 본인확인을 다시 해도 풀리지 않아요.',
  ],
  DEMO_WRITE_NOT_ALLOWED: ['stop', '시연 서버에서는 팀 계정만 저작권 등록 정보를 낼 수 있어요.'],
  ACCESS_DENIED: ['stop', '이 계정은 저작권 등록 정보를 낼 수 없어요. 활동 중인 아티스트 계정만 낼 수 있어요.'],
  INVALID_MUSIC_ID: ['stop', '주소의 곡 ID가 올바르지 않아요. 주소를 다시 확인해 주세요.'],
  MUSIC_NOT_FOUND: ['stop', '내 곡에서 이 곡을 찾지 못했어요. 지운 곡이거나 다른 아티스트의 곡이에요.'],
  MUSIC_RIGHTS_SUSPENDED: ['stop', '권리 신고로 중단된 곡이라 등록 정보를 낼 수 없어요.'],
  VALIDATION_ERROR: ['stop', `서버가 입력 값을 받지 않았어요. 등록번호(1~${REGISTRATION_NUMBER_MAX}자)와 등록증 파일을 다시 확인해 주세요.`],
  UNSUPPORTED_CERTIFICATE_FORMAT: ['stop', '등록증은 PDF, JPEG, PNG 파일만 낼 수 있어요. 파일 내용이 이 형식이 아니면 받지 않아요.'],
  CERTIFICATE_TOO_LARGE: ['stop', '등록증은 5MB 이하여야 해요.'],
  FILE_TOO_LARGE: ['stop', '파일이 너무 커요. 등록증은 5MB 이하로 내 주세요.'],
  COPYRIGHT_REGISTRATION_ALREADY_USED: ['stop', '이 등록번호는 내 다른 곡에 이미 냈어요. 한 등록번호는 곡 하나에만 낼 수 있어요.'],
  COPYRIGHT_REGISTRY_UNAVAILABLE: ['retry', '등록부를 조회하지 못했어요. 잠시 뒤 다시 내 주세요. 곡은 바뀌지 않았어요.'],
  COPYRIGHT_REGISTRATION_BUSY: ['retry', '서버가 바빠 처리하지 못했어요. 잠시 뒤 다시 내 주세요. 곡은 바뀌지 않았어요.'],
  SERVER_BUSY: ['retry', '서버가 바빠 처리하지 못했어요. 잠시 뒤 다시 내 주세요.'],
  AUTHENTICATION_REQUIRED: ['login', '로그인 시간이 지났어요. 다시 로그인한 뒤 내 주세요. 등록증 파일은 다시 골라야 해요.'],
  TOO_MANY_REQUESTS: ['wait', '요청이 너무 많아요. 잠시 뒤에 다시 내 주세요.'],
  INVALID_RESPONSE: ['retry', '서버 응답을 읽지 못했어요. 결과를 보려면 다시 내 주세요. 다시 내도 곡의 결과는 같아요.'],
};
// 응답을 받지 못했거나 5xx: 자동으로 다시 보내지 않는다. 다시 낼 때마다 등록부 조회 횟수를 쓰기 때문 (계약 §3.2 "화면이 할 일")
const NETWORK = ['retry', '응답을 받지 못했어요. 결과를 보려면 다시 내 주세요. 다시 내도 곡의 결과는 같아요.'];

export function copyrightErrorOf({ code, retryAfterSeconds = null } = {}) {
  if (code === 'TOO_MANY_REQUESTS' && retryAfterSeconds) {
    return { kind: 'wait', message: `요청이 너무 많아요. ${formatWait(retryAfterSeconds)} 뒤에 다시 낼 수 있어요. 적은 등록번호와 고른 파일은 그대로 있어요.` };
  }
  const [kind, message] = Object.hasOwn(ERRORS, code ?? '') ? ERRORS[code] : NETWORK;
  return { kind, message };
}

// 곡 목록 조회 실패 안내 (계약 §1.2). 목록을 못 읽어도 제출은 할 수 있다(최종 판정은 서버)
export function listErrorOf({ code } = {}) {
  if (code === 'AUTHENTICATION_REQUIRED') return '로그인 시간이 지났어요. 다시 로그인해 주세요.';
  if (code === 'ACCESS_DENIED') return '아티스트 계정만 내 곡을 볼 수 있어요.';
  return '내 곡 목록을 불러오지 못해 곡 제목을 보여 줄 수 없어요. 등록 정보는 낼 수 있어요.';
}
