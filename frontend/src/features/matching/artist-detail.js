// 아티스트 정보 모달에 보일 값 (NSU-260, Figma '아티스트 정보 창 시안')
// 추천 항목(계약 02 §2.1: artistId, artist, trustProfile)과 프로필 열람(계약 09 §4.2) 결과를 합친다.
// 화면 없이 값만 다루는 순수 함수 (실행 테스트: node --test src/features/matching/artist-detail.test.js)
import { artistTypeName } from '../events/event-codes.js';
import { feeText, regionText } from '../my-page/saved-artists.js';
import { describeVerifications } from '../my-page/verification-badge.js';
import { knownGenres } from './genre-palette.js';
import { trustSummary } from './recommendation-card.js';

// item: 추천 항목, profile: toArtistProfile 결과(없으면 null)
// 반환: 모달이 그릴 값. 프로필이 없으면(exists false) noProfile: true이고 프로필 칸은 비움
export function artistDetailView(item, profile) {
  const hasProfile = Boolean(profile?.exists);
  const name = (hasProfile ? profile.name : null) ?? item?.artist?.name ?? null;
  const { badgeItems, listItems } = describeVerifications(item?.trustProfile?.verifications ?? []);
  const trust = trustSummary(item?.trustProfile);
  const types = hasProfile ? profile.artistTypes.map(artistTypeName).filter(Boolean) : [];
  return {
    artistId: item?.artistId ?? null,
    name: name ?? '이름 없는 아티스트',
    initial: (name ?? '?').slice(0, 1),
    image: profile?.profileImageUrl ?? item?.artist?.profileImageUrl ?? null,
    badge: { badgeItems, listItems },
    noProfile: !hasProfile,
    sub: hasProfile ? types.join(', ') : '프로필을 아직 채우지 않았어요',
    genres: hasProfile ? knownGenres(profile.genres) : [],
    bio: hasProfile ? profile.bio : null,
    meta: hasProfile
      ? [
          ['공연 형태', types.join(', ') || '정하지 않았어요'],
          ['출연료', feeText(profile.feeMin, profile.feeMax) || '정하지 않았어요'],
          ['공연 가능 지역', regionText(profile.regionCodes) || '정하지 않았어요'],
        ]
      : [],
    // 확인 항목: 배지 색을 켜는 항목은 파랑, 켜지 않는 항목은 회색 (verification-badge.js)
    checks: listItems.map((label) => ({ label, lights: badgeItems.includes(label) })),
    reliability: trust.reliability,
    activity: trust.activity,
    risks: trust.risks,
  };
}

// 프로필을 읽지 못했을 때 모달이 보일 것
//   gone: 볼 수 없는 아티스트(404). 정지와 탈퇴를 구분하지 않는다 (계약 09 §4.2)
//   login: 로그인 시간이 지남, retry: 그 밖의 실패 ([다시 시도])
export function profileErrorView(error) {
  if (error?.code === 'ARTIST_NOT_FOUND' || error?.code === 'INVALID_ARTIST_ID' || error?.status === 404) {
    return { kind: 'gone', message: '지금은 볼 수 없는 아티스트예요.' };
  }
  if (error?.code === 'AUTHENTICATION_REQUIRED' || error?.status === 401) {
    return { kind: 'login', message: '로그인 시간이 지났어요. 다시 로그인한 뒤 열어 주세요.' };
  }
  return { kind: 'retry', message: '프로필을 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.' };
}
