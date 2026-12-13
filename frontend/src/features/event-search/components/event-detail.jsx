import Icon from '../../../components/common/icon.jsx';
import Tag from '../../../components/common/tag.jsx';
import { formatBytes } from '../../my-page/event-place.js';
import { budgetText } from '../../my-page/organizer-events.js';
import { detailNotes, detailTags, musicConditionsText, siteInfoRows, timeRangeText } from '../event-detail-rules.js';
import { shortRegion } from '../event-search.js';
import EventPlaceBlock from './event-place-block.jsx';

// 행사 상세 (NSU-116): 행사 등록(NSU-115)과 같은 항목을 같은 순서로 보여 줍니다.
// 일정·조건 → 장소 → 행사 설명 → 특이사항 → 무대 도면, 오른쪽에 예산과 지원하기
// 지원하기(APP-057)는 applySlot(offers/components/apply-panel.jsx, NSU-265)이 그립니다. 없으면 안내만 하는 버튼.
// 실제 행사 API로 연 상세(NSU-197)도 이 화면을 씁니다.
//   backLabel: 돌아가기 버튼 글자 (onBack이 없으면 버튼을 그리지 않음)
//   showStagePlan: 무대 도면 칸. 행사 API에는 도면 칸이 없어 서버 행사에서는 숨김
//   applyNote: 지원하기 버튼 아래 안내 (applySlot이 없을 때)
//   applySlot: 예산 아래 [지원하기] 자리에 그릴 내용 (지원·섭외 요청 칸, NSU-265)
//   children: 본문 칸 맨 아래에 붙일 내용 (공개 행사 댓글 NSU-192 자리)
export default function EventDetail({
  event,
  onBack,
  onApply,
  backLabel = '행사 위치로 돌아가기',
  showStagePlan = true,
  applyNote = '체험판에서는 지원서를 보내지 않아요.',
  applySlot = null,
  children,
}) {
  const music = musicConditionsText(event);
  const facts = [
    ['비워 둘 시간', timeRangeText(event)],
    ['공연 시간', `그중 ${event.performanceMinutes}분`],
    ['원하는 공연', event.artistType],
    ['장르', event.genres.join(', ')],
    ...(music ? [['음악 조건', music]] : []),
    ['예상 관객', `${event.audience.toLocaleString()}명`],
    ['예산', budgetText(event)],
  ];
  const notes = detailNotes(event);
  const site = siteInfoRows(event.details);
  const isCancelled = event.status === 'CANCELLED';
  const plan = event.stagePlan;
  const planKind = plan ? (plan.name.split('.').pop() || '').toUpperCase() : '';

  return (
    <article
      className="es-detail"
      aria-labelledby="es-detail-title"
    >
      {onBack && (
        <button
          type="button"
          className="text-button es-back"
          onClick={onBack}
        >
          <Icon
            name="chevron-left"
            size={16}
          />
          {backLabel}
        </button>
      )}
      <header className="es-detail-head">
        <div className="tags">
          {detailTags(event).map((tag) => (
            <Tag
              key={tag.text}
              tone={tag.tone}
            >
              {tag.text}
            </Tag>
          ))}
        </div>
        <h1
          id="es-detail-title"
          tabIndex={-1}
        >
          {event.name}
        </h1>
        <p>
          {shortRegion(event)}, {event.venue}
        </p>
        {notes.map((note) => (
          <p
            key={note}
            className="es-detail-note"
          >
            {note}
          </p>
        ))}
      </header>

      <div className="es-detail-layout">
        <div className="es-detail-main">
          <section className="panel es-card">
            <h2>일정·조건</h2>
            <dl className="es-facts">
              {facts.map(([label, value]) => (
                <div key={label}>
                  <dt>{label}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
            <p className="es-card-note">
              비워 둘 시간은 아티스트가 그날 비워 둬야 하는 시간대이고, 공연 시간은 그 안에서 무대에 서는
              길이예요.
            </p>
          </section>

          <section className="panel es-card">
            <h2>장소</h2>
            <EventPlaceBlock event={event} />
          </section>

          <section className="panel es-card">
            <h2>행사 설명</h2>
            <p className="es-text">{event.description}</p>
          </section>

          <section className="panel es-card">
            <h2>
              현장 정보 <small>리허설, 무대, 장비, 제공하는 것</small>
            </h2>
            {site.length ? (
              <dl className="es-facts es-site">
                {site.map(([label, value]) => (
                  <div key={label}>
                    <dt>{label}</dt>
                    <dd>{value}</dd>
                  </div>
                ))}
              </dl>
            ) : (
              <p className="es-none">따로 적은 현장 정보가 없어요.</p>
            )}
          </section>

          <section className="panel es-card">
            <h2>
              특이사항 <small>행사 관계자가 적은 내용이에요</small>
            </h2>
            {event.notes ? (
              <p className="es-text">{event.notes}</p>
            ) : (
              <p className="es-none">따로 적은 특이사항이 없어요.</p>
            )}
          </section>

          {showStagePlan && (
          <section className="panel es-card">
            <h2>무대 도면</h2>
            {plan ? (
              <div className="es-plan">
                <span
                  className="es-plan-icon"
                  aria-hidden="true"
                >
                  <Icon
                    name="file"
                    size={24}
                  />
                </span>
                <span>
                  <strong>{plan.name}</strong>
                  <small>
                    {planKind} 파일, {formatBytes(plan.size)}
                  </small>
                </span>
                <small className="es-plan-note">체험판이라 도면 파일은 열어 볼 수 없어요.</small>
              </div>
            ) : (
              <p className="es-none">행사 관계자가 올린 도면이 없어요. 무대 정보는 특이사항을 확인해 주세요.</p>
            )}
          </section>
          )}
          {children}
        </div>

        <aside
          className="panel es-apply"
          aria-label="예산과 지원하기"
        >
          <span className="es-apply-label">예산</span>
          <strong className="es-apply-budget">{budgetText(event)}</strong>
          <p>출연료는 지원할 때 적고, 행사 관계자와 협의해서 정해요.</p>
          {applySlot ?? (
            <>
              <button
                type="button"
                className="primary full"
                disabled={isCancelled}
                onClick={onApply}
              >
                이 행사에 지원하기
              </button>
              <small>{isCancelled ? '취소된 행사라 지원할 수 없어요.' : applyNote}</small>
            </>
          )}
        </aside>
      </div>
    </article>
  );
}
