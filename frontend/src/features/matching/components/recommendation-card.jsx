import { useId } from 'react';
import Icon from '../../../components/common/icon.jsx';
import VerifiedBadge from '../../my-page/components/verified-badge.jsx';
import { describeVerifications } from '../../my-page/verification-badge.js';
import {
  availabilityNote,
  cardTags,
  conditionNames,
  orderedReasons,
  similarityText,
  trustSummary,
} from '../recommendation-card.js';

// 추천 곡 카드 하나 (계약 02 §2.1, NSU-126·90). 즉시 추천에서는 곡 재생이 없어 재생 버튼을 두지 않는다(계약 §8.3)
// item: recommendations[] 원소, expanded: 자세히 펼침, onToggle: 펼치기·접기
export default function RecommendationCard({ item, expanded, onToggle }) {
  const ids = useId();
  const similarity = similarityText(item.matching?.musicSimilarity);
  const note = availabilityNote(item.availability);
  const reasons = orderedReasons(item.matching?.reasons);
  const conditions = conditionNames(item.eligibility?.passedConditions);
  const trust = trustSummary(item.trustProfile);
  const tags = cardTags(item);
  const badge = describeVerifications(item.trustProfile?.verifications ?? []);
  const name = item.artist?.name || '이름 없는 아티스트';

  return (
    <li className={`rec-card${expanded ? ' is-open' : ''}`}>
      <div className="rec-card-head">
        <span
          className="rec-rank"
          aria-label={`${item.rank}위`}
        >
          {item.rank}
        </span>
        <span
          className="rec-avatar"
          aria-hidden="true"
        >
          {name.slice(0, 1)}
        </span>
        <div className="rec-title">
          <h3 id={`${ids}-title`}>{item.music?.title || '제목 없는 곡'}</h3>
          <p>
            <span>{name}</span>
            <VerifiedBadge
              badgeItems={badge.badgeItems}
              listItems={badge.listItems}
              size={16}
            />
            {item.isNewArtist && <span className="rec-new">신규</span>}
          </p>
          {tags.length > 0 && (
            <ul
              className="rec-tags"
              aria-label="신뢰 정보 요약"
            >
              {tags.map((tag) => (
                <li
                  key={tag.text}
                  className={tag.tone === 'risk' ? 'is-risk' : undefined}
                >
                  {tag.text}
                </li>
              ))}
            </ul>
          )}
        </div>
        {similarity !== null && (
          <p className="rec-similarity">
            <span>음악 유사도</span>
            <strong>{similarity}</strong>
          </p>
        )}
        <button
          type="button"
          className="rec-toggle"
          aria-expanded={expanded}
          aria-controls={`${ids}-detail`}
          aria-describedby={`${ids}-title`}
          onClick={onToggle}
        >
          {expanded ? '접기' : '자세히'}
          <Icon
            name="chevron-down"
            size={16}
          />
        </button>
      </div>

      {note && (
        <p className="rec-note">
          <Icon
            name="info"
            size={16}
          />
          {note}
        </p>
      )}

      <div
        id={`${ids}-detail`}
        className="rec-detail"
        hidden={!expanded}
      >
        {reasons.length > 0 && (
          <section>
            <h4>추천 이유</h4>
            <dl className="rec-reasons">
              {reasons.map((reason) => (
                <div key={`${reason.item}-${reason.index}`}>
                  <dt>{reason.name}</dt>
                  <dd>{reason.text}</dd>
                </div>
              ))}
            </dl>
          </section>
        )}
        {conditions.length > 0 && (
          <section>
            <h4>통과한 필수 조건</h4>
            <ul className="rec-conditions">
              {conditions.map((text) => (
                <li key={text}>{text}</li>
              ))}
            </ul>
          </section>
        )}
        <section>
          <h4>신뢰 정보</h4>
          <ul className="rec-trust">
            <li>{trust.reliability}</li>
            <li>{trust.activity}</li>
            {trust.risks.map((text) => (
              <li
                key={text}
                className="is-risk"
              >
                {text}
              </li>
            ))}
          </ul>
        </section>
      </div>
    </li>
  );
}
