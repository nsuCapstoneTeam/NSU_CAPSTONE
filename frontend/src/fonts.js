// 화면 글꼴 (NSU-213, ADR docs/adr/demo_environment/00_demo_signup_screen_and_notices.md §7)
// Google Fonts에서 불러오면 약관에 동의하기 전에 방문자 IP가 Google로 가므로, @fontsource 패키지로 빌드에 넣어
// 이 서버(같은 출처)에서 냅니다. 글꼴 이름은 CSS의 font-family와 같습니다. 6종 모두 OFL-1.1입니다.
// 한글 글꼴은 글자 범위별로 나뉘어 있어, 화면에 쓰인 글자의 파일만 받습니다.
// 글꼴을 더하거나 굵기를 바꾸면 이 목록과 package.json을 함께 고칩니다 (same-origin-assets.test.js가 목록을 확인).

// 본문·버튼: Noto Sans KR 400~900
import '@fontsource/noto-sans-kr/400.css';
import '@fontsource/noto-sans-kr/500.css';
import '@fontsource/noto-sans-kr/600.css';
import '@fontsource/noto-sans-kr/700.css';
import '@fontsource/noto-sans-kr/800.css';
import '@fontsource/noto-sans-kr/900.css';
// 로그인 화면 (DESIGN.md 3): 영어 Fredoka 500·600, 한글 Gowun Dodum, 굵은 한글 Jua, 제목 Pacifico
import '@fontsource/fredoka/500.css';
import '@fontsource/fredoka/600.css';
import '@fontsource/gowun-dodum/400.css';
import '@fontsource/jua/400.css';
import '@fontsource/pacifico/400.css';
// 홈 첫 화면 제목 (DESIGN.md 3): Gasoek One
import '@fontsource/gasoek-one/400.css';
