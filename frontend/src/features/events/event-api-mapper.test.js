import test from 'node:test';
import assert from 'node:assert/strict';
import { fromResponse, toRequestBody } from './event-api-mapper.js';
import { EMPTY_DETAILS, normalizeEvent, toFormValues } from '../my-page/organizer-events.js';
import { VENUE_TYPE_CODES, currentGenres, genreCode, isKnownVenueType, venueTypeLabel } from './event-codes.js';

// 화면에서 저장하려는 행사 (normalizeEvent를 거친 값)
const EVENT = normalizeEvent({
  name: ' 2026 가을 축제 ',
  eventType: '대학 축제',
  date: '2026-10-30',
  startTime: '22:00',
  endTime: '02:00',
  address: '서울 마포구 연남로 45',
  regionCode: '11440',
  region: '',
  venue: '대운동장 무대',
  artistType: '상관없음',
  genres: ['록', '힙합·랩'],
  budgetMin: '30',
  budgetMax: '50',
  audience: '500',
  performanceMinutes: '40',
  description: '야외 무대',
  notes: '주차 2대',
  details: { ...EMPTY_DETAILS, rehearsal: '30분', isMealProvided: true, isPaProvided: false },
  stagePlan: { name: 'plan.pdf', size: 10 },
  visibility: 'PRIVATE',
});

test('요청 본문: 코드로 바꾸고, 만 원을 원으로, 다음 날 종료 날짜를 넣는다', () => {
  const body = toRequestBody(EVENT);
  assert.equal(body.name, '2026 가을 축제');
  assert.equal(body.eventType, 'UNIVERSITY_FESTIVAL');
  assert.equal(body.startDate, '2026-10-30');
  assert.equal(body.endDate, '2026-10-31');
  assert.equal(body.artistType, null);
  assert.deepEqual(body.genres, ['ROCK', 'HIPHOP']);
  assert.equal(body.budgetMin, 300000);
  assert.equal(body.budgetMax, 500000);
  assert.equal(body.expectedAudience, 500);
  assert.equal(body.regionCode, '11440');
  assert.equal(body.visibility, 'PRIVATE');
  assert.equal(body.details.rehearsal, '30분');
  assert.equal(body.details.stageSize, null);
  assert.equal(body.details.isMealProvided, true);
  assert.equal(body.details.isPaProvided, false);
  assert.equal(body.details.isAccommodationProvided, null);
  assert.equal(body.details.otherConditions, '주차 2대');
});

test('요청 본문에는 주소와 무대 도면을 넣지 않는다 (API에 칸이 없음)', () => {
  const body = toRequestBody(EVENT);
  assert.equal('address' in body, false);
  assert.equal('stagePlan' in body, false);
  assert.equal(JSON.stringify(body).includes('연남로'), false);
});

test('응답을 화면 행사로: 한국어 이름, 만 원 단위, 상태', () => {
  const response = {
    id: 'evt-1',
    eventPartnerId: 'p-1',
    status: 'CANCELLED',
    createdAt: '2026-10-01T00:00:00Z',
    updatedAt: '2026-10-01T00:00:00Z',
    ...toRequestBody(EVENT),
  };
  const event = fromResponse(response);
  assert.equal(event.id, 'evt-1');
  assert.equal(event.status, 'CANCELLED');
  assert.equal(event.eventType, '대학 축제');
  assert.equal(event.artistType, '상관없음');
  assert.deepEqual(event.genres, ['록', '힙합·랩']);
  assert.equal(event.budgetMin, 30);
  assert.equal(event.audience, 500);
  assert.equal(event.date, '2026-10-30');
  assert.equal(event.endDate, '2026-10-31');
  assert.equal(event.address, '');
  assert.equal(event.stagePlan, null);
  assert.equal(event.notes, '주차 2대');
  assert.equal(event.details.stageSize, '');
  assert.equal(event.details.isMealProvided, true);
});

test('예전 체험 장르 이름도 코드로 바꾸고, 모르는 코드는 그대로 둔다', () => {
  assert.equal(genreCode('힙합'), 'HIPHOP');
  assert.equal(genreCode('DJ'), 'ELECTRONIC');
  assert.deepEqual(currentGenres(['힙합', '보컬', '재즈']), ['힙합·랩', '재즈']);
  const event = fromResponse({ ...toRequestBody(EVENT), id: 'e', status: 'OPEN', genres: ['NEW_GENRE'], eventType: 'NEW_TYPE' });
  assert.deepEqual(event.genres, ['NEW_GENRE']);
  assert.equal(event.eventType, 'NEW_TYPE');
});

test('음악 조건(mood·tempo·vocal)은 편집 화면을 거쳐 제목만 바꿔 저장해도 요청 본문에 그대로 남는다', () => {
  const saved = { ...toRequestBody(EVENT), id: 'evt-2', status: 'OPEN', mood: 'CALM', tempo: 'SLOW', vocal: 'INSTRUMENTAL' };
  const form = { ...toFormValues(fromResponse(saved)), name: '제목만 바꿈' };
  const body = toRequestBody(normalizeEvent(form));
  assert.equal(body.name, '제목만 바꿈');
  assert.equal(body.mood, 'CALM');
  assert.equal(body.tempo, 'SLOW');
  assert.equal(body.vocal, 'INSTRUMENTAL');
});

test('음악 조건이 없거나 null이면 요청 본문의 세 값은 null이다 (필드를 빼지 않는다)', () => {
  const beforeNsu121 = { ...toRequestBody(EVENT), id: 'evt-3', status: 'OPEN' };
  delete beforeNsu121.mood;
  delete beforeNsu121.tempo;
  delete beforeNsu121.vocal;
  const withNulls = { ...beforeNsu121, mood: null, tempo: null, vocal: null };
  for (const saved of [beforeNsu121, withNulls]) {
    const body = toRequestBody(normalizeEvent(toFormValues(fromResponse(saved))));
    assert.equal(body.mood, null);
    assert.equal(body.tempo, null);
    assert.equal(body.vocal, null);
  }
});

// 장소 종류·주소와 버전 (계약 03 §3.1·§3.5·§5.4, NSU-229)
test('장소 종류와 장소 주소는 편집 화면을 거쳐 저장해도 요청 본문에 그대로 남는다', () => {
  const saved = { ...toRequestBody(EVENT), id: 'evt-4', status: 'OPEN', venueType: 'OUTDOOR', venueAddress: '서울 마포구 와우산로 94', revision: 3 };
  const form = { ...toFormValues(fromResponse(saved)), name: '제목만 바꿈' };
  const body = toRequestBody(normalizeEvent(form));
  assert.equal(body.venueType, 'OUTDOOR');
  assert.equal(body.venueAddress, '서울 마포구 와우산로 94');
});

test('장소 종류와 장소 주소가 없는 행사는 null로 보낸다 (필드를 빼지 않는다)', () => {
  const saved = { ...toRequestBody(EVENT), id: 'evt-5', status: 'OPEN' };
  delete saved.venueType;
  delete saved.venueAddress;
  const body = toRequestBody(normalizeEvent(toFormValues(fromResponse(saved))));
  assert.equal(body.venueType, null);
  assert.equal(body.venueAddress, null);
});

test('응답의 revision을 보관하고, 편집 화면을 거쳐도 그대로 남는다. 요청 본문에는 넣지 않는다', () => {
  const saved = { ...toRequestBody(EVENT), id: 'evt-6', status: 'OPEN', revision: 7 };
  const event = fromResponse(saved);
  assert.equal(event.revision, 7);
  const form = normalizeEvent({ ...toFormValues(event), name: '바꿈' });
  assert.equal(form.revision, 7);
  assert.equal('revision' in toRequestBody(form), false);
});

test('revision이 없거나 정수가 아니면 null로 보관한다', () => {
  for (const revision of [undefined, null, -1, 1.5, '3']) {
    const event = fromResponse({ ...toRequestBody(EVENT), id: 'evt-7', status: 'OPEN', revision });
    assert.equal(event.revision, null);
  }
  assert.equal(fromResponse({ ...toRequestBody(EVENT), id: 'evt-8', revision: 0 }).revision, 0);
});

test('폼에서 고른 장소 종류 코드를 그대로 보내고, 화면이 모르는 코드도 바꾸지 않는다 (NSU-229)', () => {
  assert.equal(toRequestBody({ ...EVENT, venueType: 'CAFE_BAR' }).venueType, 'CAFE_BAR');
  const saved = { ...toRequestBody(EVENT), id: 'evt-7', status: 'OPEN', venueType: 'ROOFTOP' };
  const form = toFormValues(fromResponse(saved));
  assert.equal(form.venueType, 'ROOFTOP');
  assert.equal(toRequestBody(normalizeEvent(form)).venueType, 'ROOFTOP');
});

test('장소 종류 이름: 계약의 6개, 모르는 코드는 일반 문구, 없으면 null', () => {
  assert.deepEqual(
    VENUE_TYPE_CODES.map(([code]) => code),
    ['PERFORMANCE_HALL', 'OUTDOOR', 'CAFE_BAR', 'HOTEL_WEDDING_HALL', 'SCHOOL_AUDITORIUM', 'OTHER'],
  );
  assert.equal(venueTypeLabel('HOTEL_WEDDING_HALL'), '호텔·웨딩홀');
  assert.equal(venueTypeLabel('ROOFTOP'), '그 밖의 장소');
  assert.equal(venueTypeLabel(null), null);
  assert.equal(isKnownVenueType('OUTDOOR'), true);
  assert.equal(isKnownVenueType('ROOFTOP'), false);
});
