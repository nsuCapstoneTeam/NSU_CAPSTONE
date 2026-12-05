// 같은 출처 규칙 테스트 (NSU-213, ADR demo_environment/00 §7)
// 화면을 여는 것만으로 다른 서버에 요청이 가지 않게, index.html과 src의 CSS가 외부 주소를 불러오지 않는지 확인합니다.
// 스크립트나 서버 응답이 만드는 요청은 여기서 보지 못하므로 배포한 화면에서 브라우저로 확인합니다(배포 요구사항 F4).
// (실행: node --test src/same-origin-assets.test.js)
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
const src = join(root, 'src');

function cssFiles(dir) {
  return readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) return cssFiles(path);
    return entry.name.endsWith('.css') ? [path] : [];
  });
}

// url(...), @import, href="...", src="..." 가 http://, https://, // 로 시작하는 주소를 가리키는지
const EXTERNAL = /(url\(\s*['"]?|@import\s+(url\(\s*)?['"]?|\b(?:href|src)\s*=\s*['"]?)\s*(?:https?:)?\/\//gi;

export function externalLoads(text) {
  return [...text.matchAll(EXTERNAL)].map((match) => match[0]);
}

test('외부 주소를 찾아낸다 (검사 자체 확인)', () => {
  assert.equal(externalLoads("@import url('https://fonts.googleapis.com/css2');").length, 1);
  assert.equal(externalLoads('a { background: url(//cdn.example.com/x.png) }').length, 1);
  assert.equal(externalLoads('<link href="https://example.com/a.css">').length, 1);
  assert.equal(externalLoads('<script src="http://example.com/a.js"></script>').length, 1);
  assert.equal(externalLoads("a { background: url('./bg.png') } <link href=\"/favicon.svg\">").length, 0);
});

test('index.html은 외부 주소를 불러오지 않는다', () => {
  assert.deepEqual(externalLoads(readFileSync(join(root, 'index.html'), 'utf8')), []);
});

test('src의 CSS는 외부 주소를 불러오지 않는다', () => {
  const found = cssFiles(src).flatMap((file) =>
    externalLoads(readFileSync(file, 'utf8')).map((hit) => `${file.slice(src.length + 1)}: ${hit}`),
  );
  assert.deepEqual(found, []);
});

test('CSS에 쓰는 글꼴 6종을 모두 같은 출처 패키지로 넣는다', () => {
  const fonts = readFileSync(join(src, 'fonts.js'), 'utf8');
  for (const pkg of ['noto-sans-kr', 'fredoka', 'gowun-dodum', 'jua', 'pacifico', 'gasoek-one']) {
    assert.match(fonts, new RegExp(`'@fontsource/${pkg}/`), pkg);
  }
});
