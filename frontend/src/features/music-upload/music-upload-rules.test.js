// 곡 업로드 입력 규칙·문구 테스트 (실행: node --test src/features/music-upload/music-upload-rules.test.js)
import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import {
  AUDIO_MAX_BYTES,
  EMPTY_FORM,
  EMPTY_RIGHTS,
  QUESTIONS,
  audioFileProblem,
  blockedAnswer,
  durationNote,
  formProblems,
  licenseFilesProblem,
  rightsProblem,
  rightsSummary,
  songTags,
  toFormData,
  uploadErrorOf,
  waitText,
  deletedSongView,
  formatDay,
  hasProcessing,
  isAnalyzable,
  isWaitingForAi,
  mergeMySongs,
} from './music-upload-rules.js';
import { WARRANTY_VERSION } from './music-rights-warranty.js';

const mp3 = (size = 1000, name = 'song.mp3') => new File([new Uint8Array(size)], name, { type: 'audio/mpeg' });
const pdf = (name = 'license.pdf', size = 100) => new File([new Uint8Array(size)], name, { type: 'application/pdf' });
const READY = {
  ...EMPTY_FORM,
  file: mp3(),
  title: '  봄비  ',
  isCover: false,
  isOwnComposition: true,
  hasThirdPartyRights: false,
  isCollectivelyManaged: false,
  agreed: true,
};

describe('기본값 없는 네 질문 (계약 §2.1)', () => {
  it('처음에는 모두 고르지 않은 상태이고, 답하지 않으면 모달을 완료할 수 없다', () => {
    for (const { key } of QUESTIONS) assert.equal(EMPTY_FORM[key], null, key);
    assert.equal(rightsProblem(EMPTY_RIGHTS), '네 질문에 모두 답해 주세요.');
    assert.equal(rightsProblem({ ...READY, isCover: null }), '네 질문에 모두 답해 주세요.');
  });

  it('받지 않는 답이나 빠진 이용허락서가 있으면 모달을 완료할 수 없다', () => {
    assert.match(rightsProblem({ ...READY, isCollectivelyManaged: true }), /신탁/);
    assert.match(rightsProblem({ ...READY, hasThirdPartyRights: true, licenseFiles: [] }), /이용허락서/);
    assert.match(rightsProblem({ ...READY, hasThirdPartyRights: true, licenseFiles: [new File(['x'], 'a.docx')] }), /PDF/);
    assert.equal(rightsProblem({ ...READY, hasThirdPartyRights: true, licenseFiles: [pdf()] }), '');
    assert.equal(rightsProblem(READY), '');
  });

  it('완료한 답을 한 줄로 요약한다 (가운뎃점 없이)', () => {
    assert.equal(rightsSummary(READY), '커버곡 아님, 직접 만든 곡, 다른 권리자 없음, 신탁 안 함');
    assert.equal(
      rightsSummary({ ...READY, hasThirdPartyRights: true, licenseFiles: [pdf(), pdf('b.pdf')] }),
      '커버곡 아님, 직접 만든 곡, 다른 권리자 있음(이용허락서 2개), 신탁 안 함',
    );
  });

  it('MVP에서 받지 않는 답은 보내기 전에 막는다', () => {
    assert.match(blockedAnswer({ ...READY, isCover: true }), /커버곡/);
    assert.match(blockedAnswer({ ...READY, isOwnComposition: false }), /직접/);
    assert.match(blockedAnswer({ ...READY, isCollectivelyManaged: true }), /신탁/);
    assert.equal(blockedAnswer({ ...READY, hasThirdPartyRights: true }), '');
    assert.equal(blockedAnswer(READY), '');
  });
});

describe('파일 검사', () => {
  it('음원은 MP3, 10MiB 이하', () => {
    assert.equal(audioFileProblem(mp3()), '');
    assert.equal(audioFileProblem(mp3(AUDIO_MAX_BYTES)), '');
    assert.match(audioFileProblem(mp3(AUDIO_MAX_BYTES + 1)), /10MB/);
    assert.match(audioFileProblem(new File(['x'], 'a.wav', { type: 'audio/wav' })), /MP3/);
  });

  it('이용허락서는 PDF·JPEG·PNG, 5MiB 이하, 5개까지', () => {
    assert.equal(licenseFilesProblem([pdf(), new File(['x'], 'a.PNG'), new File(['x'], 'b.jpeg')]), '');
    assert.match(licenseFilesProblem([new File(['x'], 'a.docx')]), /PDF, JPEG, PNG/);
    assert.match(licenseFilesProblem([pdf('big.pdf', 5 * 1024 * 1024 + 1)]), /5MB/);
    assert.match(licenseFilesProblem(Array.from({ length: 6 }, (_, i) => pdf(`l${i}.pdf`))), /5개/);
  });

  it('브라우저가 잰 길이는 안내만 한다', () => {
    assert.equal(durationNote(58.2), '길이 약 58초');
    assert.match(durationNote(70), /56~60초/);
    assert.equal(durationNote(NaN), '');
  });
});

describe('보낼 수 있는지 (계약 §2.1)', () => {
  it('모두 채우면 문제가 없다', () => {
    assert.deepEqual(formProblems(READY), []);
  });

  it('권리 확인을 마치지 않았으면 그 한 줄만 보인다', () => {
    assert.deepEqual(formProblems({ ...READY, ...EMPTY_RIGHTS, agreed: false }), ['권리 확인과 이용 동의를 마쳐 주세요.']);
  });

  it('동의했어도 권리 답이 맞지 않으면 올릴 수 없다 (방어)', () => {
    assert.ok(formProblems({ ...READY, hasThirdPartyRights: true }).some((p) => /이용허락서/.test(p)));
    assert.deepEqual(formProblems({ ...READY, hasThirdPartyRights: true, licenseFiles: [pdf()] }), []);
  });

  it('동의하지 않으면, 제목이 비었거나 100자를 넘으면 올릴 수 없다', () => {
    assert.ok(formProblems({ ...READY, agreed: false }).some((p) => /동의/.test(p)));
    assert.ok(formProblems({ ...READY, title: '   ' }).some((p) => /제목/.test(p)));
    assert.ok(formProblems({ ...READY, title: '가'.repeat(101) }).some((p) => /100자/.test(p)));
    assert.deepEqual(formProblems({ ...READY, title: '가'.repeat(100) }), []);
  });
});

describe('요청 본문 (계약 §2.1)', () => {
  it('불리언은 문자열, 동의 문구 버전을 붙이고, 제목은 앞뒤 공백을 지운다', () => {
    const body = toFormData(READY);
    assert.equal(body.get('file').name, 'song.mp3');
    assert.equal(body.get('title'), '봄비');
    assert.equal(body.get('isCover'), 'false');
    assert.equal(body.get('isOwnComposition'), 'true');
    assert.equal(body.get('hasThirdPartyRights'), 'false');
    assert.equal(body.get('isCollectivelyManaged'), 'false');
    assert.equal(body.get('isRightsWarranted'), 'true');
    assert.equal(body.get('rightsWarrantyVersion'), WARRANTY_VERSION);
    assert.equal(body.get('rightsWarrantyVersion'), 'v1');
    assert.deepEqual(body.getAll('licenseFiles'), []);
  });

  it('이용허락서는 제3자 권리가 있을 때만 licenseFiles로 반복해 보낸다', () => {
    const files = [pdf('a.pdf'), pdf('b.pdf')];
    assert.equal(toFormData({ ...READY, hasThirdPartyRights: true, licenseFiles: files }).getAll('licenseFiles').length, 2);
    assert.deepEqual(toFormData({ ...READY, hasThirdPartyRights: false, licenseFiles: files }).getAll('licenseFiles'), []);
  });
});

describe('실패 안내 (계약 §2.3 "화면이 할 일", §4)', () => {
  it('본인확인, 문구 변경, 요청 한도를 나눠 안내한다', () => {
    assert.equal(uploadErrorOf({ code: 'IDENTITY_VERIFICATION_REQUIRED' }).kind, 'identity');
    assert.equal(uploadErrorOf({ code: 'REQUIRED_TERMS_NOT_AGREED' }).kind, 'terms');
    assert.equal(uploadErrorOf({ code: 'TOO_MANY_REQUESTS' }).kind, 'wait');
  });

  it('429 알림에는 시간을 고정해 두지 않고, 남은 시간은 초 단위까지 보인다 (CodeRabbit 리뷰)', () => {
    assert.doesNotMatch(uploadErrorOf({ code: 'TOO_MANY_REQUESTS', retryAfterSeconds: 90 }).message, /\d/);
    assert.equal(waitText(45), '45초');
    assert.equal(waitText(90), '1분 30초');
    assert.equal(waitText(61), '1분 1초');
    assert.equal(waitText(120), '2분');
    assert.equal(waitText(0.2), '1초');
  });

  it('계약의 화면 문구를 따른다', () => {
    assert.match(uploadErrorOf({ code: 'MUSIC_ALREADY_UPLOADED' }).message, /^이미 올린 곡이에요/);
    assert.match(uploadErrorOf({ code: 'MUSIC_RIGHTS_SUSPENDED' }).message, /권리 신고로 중단된 파일이라 올릴 수 없어요/);
    assert.doesNotMatch(uploadErrorOf({ code: 'MUSIC_AUDIO_REJECTED' }).message, /음질|품질/);
    assert.equal(uploadErrorOf({ code: 'MUSIC_RIGHTS_SUSPENDED' }).kind, 'stop');
  });

  it('연결 실패와 모르는 code는 다시 올리기다', () => {
    assert.equal(uploadErrorOf({ code: 'NETWORK_ERROR' }).kind, 'retry');
    assert.equal(uploadErrorOf({ code: 'SOMETHING_NEW' }).kind, 'retry');
  });
});

describe('올린 곡의 상태 꼬리표 (계약 §1.1, 김동엽 화면 안내)', () => {
  const texts = (song) => songTags(song).map((t) => t.text);

  it('분석 중은 실패처럼 보이지 않는다', () => {
    assert.deepEqual(songTags({ audioStatus: 'PROCESSING' }), [{ text: '분석 중', tone: 'muted', live: true }]);
  });

  it('추천에 쓰이는 곡, 분석하지 못한 곡', () => {
    assert.deepEqual(texts({ audioStatus: 'ACTIVE' }), ['추천에 쓰이는 곡']);
    assert.deepEqual(texts({ audioStatus: 'FAILED' }), ['분석하지 못한 곡이에요. 추천에 나오지 않아요']);
  });

  it('재생 중단과 시연용 가상 등록부 일치를 함께 보인다', () => {
    assert.deepEqual(texts({ audioStatus: 'ACTIVE', isSuspended: true, isRegistrationMatched: true, registrySource: 'DEMO' }), [
      '추천에 쓰이는 곡',
      '재생 중단',
      '시연용 가상 등록부와 일치',
    ]);
  });

  it('모르는 상태와 등록부는 지어내지 않는다', () => {
    assert.deepEqual(texts({ audioStatus: 'QUEUED' }), []);
    assert.deepEqual(texts({ isRegistrationMatched: true, registrySource: 'NEW_REGISTRY' }), ['저작권 등록부와 일치']);
  });

  it('음질을 평가하는 표현을 쓰지 않는다', () => {
    const all = ['PROCESSING', 'ACTIVE', 'FAILED'].flatMap((audioStatus) => texts({ audioStatus })).join(' ');
    assert.doesNotMatch(all, /음질|품질/);
  });
});

describe('문구 규칙 (DESIGN.md)', () => {
  it('한 줄에 가운뎃점은 하나까지, 긴 대시를 쓰지 않는다', () => {
    const dir = fileURLToPath(new URL('.', import.meta.url));
    for (const name of ['music-upload-rules.js', 'music-rights-warranty.js']) {
      const strings = readFileSync(`${dir}${name}`, 'utf8')
        .split('\n')
        .filter((line) => !line.trim().startsWith('//'))
        .flatMap((line) => line.match(/'[^']*'|`[^`]*`/g) ?? []);
      for (const text of strings) {
        assert.ok((text.match(/·/g) ?? []).length <= 1, `${name}: ${text}`);
        assert.doesNotMatch(text, /[–—]/, `${name}: ${text}`);
      }
    }
  });
});

describe('내 곡 목록 합치기 (계약 §1.2)', () => {
  const song = (musicId, audioStatus = 'ACTIVE') => ({ musicId, title: musicId, audioStatus });

  it('서버 목록이 기준이고, 목록에서 빠진 곡은 뺀다', () => {
    const merged = mergeMySongs([song('a'), song('gone')], { items: [song('a', 'FAILED')], deletedItems: [] });
    assert.deepEqual(merged.map((s) => [s.musicId, s.audioStatus]), [['a', 'FAILED']]);
  });

  it('방금 올려 아직 목록에 없는 곡은 앞에 남긴다', () => {
    const merged = mergeMySongs([song('new', 'PROCESSING'), song('a')], { items: [song('a')], deletedItems: [] }, new Set(['new']));
    assert.deepEqual(merged.map((s) => s.musicId), ['new', 'a']);
  });

  it('방금 올린 곡이어도 지운 곡 목록에 있으면 뺀다', () => {
    const merged = mergeMySongs([song('new', 'PROCESSING')], { items: [], deletedItems: [{ musicId: 'new' }] }, new Set(['new']));
    assert.deepEqual(merged, []);
  });

  it('분석 중인 곡이 있는지', () => {
    assert.equal(hasProcessing([song('a'), song('b', 'PROCESSING')]), true);
    assert.equal(hasProcessing([song('a')]), false);
  });
});

describe('지운 곡 한 줄 (계약 §1.2)', () => {
  it('AI가 거절해 지운 곡: 분석하지 못해 삭제됨, 지운 날, 다시 올리는 방법', () => {
    const view = deletedSongView({ musicId: 'x', title: '겨울밤', deletedReason: 'AI_INPUT_REJECTED', deletedAt: '2026-10-19T15:20:00+09:00' });
    assert.equal(view.status, '분석하지 못해 삭제됨');
    assert.equal(view.date, '10월 19일');
    assert.match(view.guide, /MP3로 다시 내보내/);
    assert.doesNotMatch(view.guide + view.status, /음질|품질|7일/);
  });

  it('모르는 이유는 제목, 삭제됨, 날짜만', () => {
    const view = deletedSongView({ musicId: 'x', title: '겨울밤', deletedReason: 'NEW', deletedAt: '2026-10-19T15:20:00+09:00' });
    assert.equal(view.status, '삭제됨');
    assert.equal(view.guide, '');
  });

  it('formatDay는 한국 시간 날짜, 읽지 못하면 빈 값', () => {
    assert.equal(formatDay('2026-12-08T16:00:00Z'), '12월 9일');
    assert.equal(formatDay('x'), '');
  });
});

// AI 추천이 꺼진 동안 올린 곡 (NSU-268, 계약 04 §1.2)
describe('AI 추천이 꺼진 동안 올린 곡의 표시와 자동 갱신 (NSU-268)', () => {
  const processing = (extra = {}) => ({ musicId: 'm', title: 'm', audioStatus: 'PROCESSING', basis: 'DECLARED', isSuspended: false, ...extra });
  const texts = (song, aiTurnedOn) => songTags(song, { aiTurnedOn }).map((t) => t.text);

  it('AI 추천이 꺼져 있으면 분석 중 대신 분석 대기이고 소리 막대가 없다', () => {
    assert.deepEqual(songTags(processing(), { aiTurnedOn: false }), [{ text: '분석 대기', tone: 'muted' }]);
  });

  it('켜져 있거나 상태를 모르면 지금처럼 분석 중이고 소리 막대가 있다', () => {
    for (const aiTurnedOn of [true, null, undefined]) {
      assert.deepEqual(songTags(processing(), { aiTurnedOn }), [{ text: '분석 중', tone: 'muted', live: true }]);
    }
  });

  it('시연용 곡은 켜짐 여부와 관계없이 분석하지 않는다는 이유를 보인다', () => {
    for (const aiTurnedOn of [true, false, null]) {
      assert.deepEqual(texts(processing({ basis: 'DEMO_SEED' }), aiTurnedOn), ['시연용 곡이라 분석하지 않아요']);
    }
  });

  it('권리 신고로 중단된 곡은 재생 중단만 보이고 분석 꼬리표가 없다', () => {
    for (const aiTurnedOn of [true, false, null]) {
      assert.deepEqual(texts(processing({ isSuspended: true }), aiTurnedOn), ['재생 중단']);
    }
  });

  it('권리 중단된 시연용 곡은 재생 중단만 보이고 시연용 곡 안내를 함께 쓰지 않는다', () => {
    for (const aiTurnedOn of [true, false, null]) {
      assert.deepEqual(texts(processing({ basis: 'DEMO_SEED', isSuspended: true }), aiTurnedOn), ['재생 중단']);
    }
  });

  it('분석을 보낼 수 있는 곡: PROCESSING이고 권리 중단도 시연용 곡도 아님', () => {
    assert.equal(isAnalyzable(processing()), true);
    assert.equal(isAnalyzable(processing({ isSuspended: true })), false);
    assert.equal(isAnalyzable(processing({ basis: 'DEMO_SEED' })), false);
    assert.equal(isAnalyzable({ ...processing(), audioStatus: 'ACTIVE' }), false);
  });

  it('자동 갱신: 꺼져 있으면 하지 않고, 켜져 있거나 모르면 한다. 분석하지 않는 곡만 있으면 하지 않는다', () => {
    const songs = [processing()];
    assert.equal(hasProcessing(songs, false), false);
    assert.equal(hasProcessing(songs, true), true);
    assert.equal(hasProcessing(songs, null), true);
    assert.equal(hasProcessing([processing({ basis: 'DEMO_SEED' }), processing({ isSuspended: true })], true), false);
  });

  it('기다리는 이유 안내: 꺼져 있고 분석을 보낼 수 있는 곡이 있을 때만', () => {
    assert.equal(isWaitingForAi([processing()], false), true);
    assert.equal(isWaitingForAi([processing()], true), false);
    assert.equal(isWaitingForAi([processing()], null), false);
    assert.equal(isWaitingForAi([processing({ basis: 'DEMO_SEED' })], false), false);
    assert.equal(isWaitingForAi([{ ...processing(), audioStatus: 'ACTIVE' }], false), false);
  });
});
