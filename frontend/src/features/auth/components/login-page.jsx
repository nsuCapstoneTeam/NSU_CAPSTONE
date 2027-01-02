import ArtistLogin from './artist-login.jsx';
import OrganizerLogin from './organizer-login.jsx';

// 로그인 화면 묶음: 두 역할 로그인 화면을 한 번에 불러옵니다 (NSU-276).
// App은 화면별로 코드를 나눠 불러오는데(lazy), 두 화면이 따로 나뉘어 있으면 처음 동전을 뒤집을 때
// 다른 역할 화면 코드를 받는 동안 '화면을 불러오는 중' 표시가 잠깐 CD 화면을 가렸습니다.
// 한 묶음이면 처음 로그인 화면을 열 때 둘 다 받아 두므로, 뒤집을 때 바로 다음 화면이 그려집니다.
// role: 'artist' | 'organizer'. 나머지 값은 그 역할 화면에 그대로 넘깁니다.
export default function LoginPage({ role, ...props }) {
  return role === 'organizer' ? <OrganizerLogin {...props} /> : <ArtistLogin {...props} />;
}
