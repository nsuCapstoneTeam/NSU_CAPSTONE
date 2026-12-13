import { useEffect, useId, useRef, useState } from 'react';
import Icon from '../../../components/common/icon.jsx';
import { artistTrustPath, openInApp } from '../../../routes.js';
import OfferComposer from '../../offers/components/offer-composer.jsx';
import VerifiedBadge from '../../my-page/components/verified-badge.jsx';
import { artistDetailView, profileErrorView } from '../artist-detail.js';
import { GENRE_COLORS, genreShortName } from '../genre-palette.js';
import { feeText } from '../../my-page/saved-artists.js';
import './artist-modal.css';

// 아티스트 정보 모달 (NSU-260, Figma '아티스트 정보 창 시안')
// 매칭 결과에서 아티스트 이름이나 사진을 누르면 연다. 그 아티스트 한 명의 정보만 보이고 다른 후보와 비교하지 않는다(AI-MATCH-054).
// 브라우저 <dialog>를 써서 열려 있는 동안 바깥은 누를 수 없고, Esc·닫기·바깥(어두운 곳)으로 닫는다.
// 닫으면 연 버튼으로 포커스가 돌아간다.
//   item: 추천 항목(계약 02 §2.1) 또는 null(닫힘)
//   profile: { status: 'loading' | 'ready' | 'error', profile?, error? } (use-artist-profiles.js)
//   save: { saved, pending, onToggle } 관심 아티스트 저장 또는 null
//   showTrustLink: 확인 항목 화면으로 가는 링크를 보일지 (서버 모드만. 체험 모드에는 그 아티스트의 화면이 없음)
//   offer: { myEvents, notify, onAddEvent } 섭외 요청 보내기 (행사 관계자, NSU-265 PR 2) 또는 null
//     [섭외 요청 보내기]를 누르면 이 창 안에서 작성 화면으로 바뀐다 (offers/components/offer-composer.jsx)
//   onRetry: 프로필 다시 읽기, onClose: 닫기
export default function ArtistModal({ item, profile, save = null, offer = null, showTrustLink = false, onRetry, onClose }) {
  const ref = useRef(null);
  const opener = useRef(null);
  // 창이 실제로 닫힌 뒤 부를 일 (행사 등록하러 가기). 있으면 원래 버튼으로 포커스를 돌리지 않는다
  const afterClose = useRef(null);
  const ids = useId();
  const open = Boolean(item);
  const [imageFailed, setImageFailed] = useState(false);
  // 섭외 요청 작성 화면을 연 아티스트 (다른 아티스트로 바뀌거나 창을 닫으면 정보 화면부터)
  const [offerFor, setOfferFor] = useState(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      opener.current = document.activeElement;
      dialog.showModal();
    }
    if (!open && dialog.open) dialog.close();
  }, [open]);

  const status = profile?.status ?? 'loading';
  const failure = status === 'error' ? profileErrorView(profile.error) : null;
  const view = item ? artistDetailView(item, status === 'ready' ? profile.profile : null) : null;
  const image = view?.image && !imageFailed ? view.image : null;
  const trustPath = view?.artistId ? artistTrustPath(view.artistId) : null;
  const composing = Boolean(offer && view?.artistId && offerFor === view.artistId);
  // 작성 화면으로 가거나 돌아올 때 포커스를 그 화면의 첫 자리로
  const moveFocus = (selector) => requestAnimationFrame(() => ref.current?.querySelector(selector)?.focus());
  const fee = status === 'ready' && profile.profile ? profile.profile : (item?.artist ?? {});

  return (
    <dialog
      ref={ref}
      className="am-dialog"
      aria-labelledby={composing ? undefined : `${ids}-title`}
      aria-label={composing ? `${view.name} 섭외 요청 보내기` : undefined}
      aria-busy={status === 'loading'}
      onCancel={(event) => {
        // Esc: 브라우저가 닫기 전에 부른 쪽 상태로 닫는다
        event.preventDefault();
        onClose();
      }}
      onClose={() => {
        const next = afterClose.current;
        afterClose.current = null;
        if (next) next();
        else opener.current?.focus?.();
        opener.current = null;
        setImageFailed(false);
        setOfferFor(null);
      }}
      onClick={(event) => {
        // 바깥(어두운 곳)을 누르면 닫힘. 안쪽 내용은 .am-inner가 감싸서 여기로 오지 않음
        if (event.target === ref.current) onClose();
      }}
    >
      {view && composing && (
        <div className="am-inner">
          <div className="am-top">
            <button
              type="button"
              className="text-button am-back"
              onClick={() => {
                setOfferFor(null);
                moveFocus('.am-offer');
              }}
            >
              ‹ 아티스트 정보로
            </button>
            <button
              type="button"
              className="am-close"
              aria-label="닫기"
              onClick={onClose}
            >
              <Icon
                name="close"
                size={18}
              />
            </button>
          </div>
          <div className="am-who">
            <span
              className="am-avatar is-small"
              aria-hidden="true"
            >
              {image ? (
                <img
                  src={image}
                  alt=""
                  onError={() => setImageFailed(true)}
                />
              ) : (
                view.initial
              )}
            </span>
            <span>
              <strong>{view.name}</strong>
              <small>{feeText(fee.feeMin ?? null, fee.feeMax ?? null) ? `출연료 ${feeText(fee.feeMin, fee.feeMax)}` : '출연료를 정하지 않았어요'}</small>
            </span>
          </div>
          <OfferComposer
            artist={{ artistId: view.artistId, name: view.name, feeMin: fee.feeMin ?? null, feeMax: fee.feeMax ?? null }}
            card={{ artist: item.artist ?? null, trustProfile: item.trustProfile ?? null }}
            myEvents={offer.myEvents}
            notify={offer.notify}
            onAddEvent={() => {
              // 창이 닫히며 포커스를 원래 버튼으로 돌린 뒤에 옮기면 그 버튼으로 되돌아가므로, 닫힌 다음에 부른다
              afterClose.current = offer.onAddEvent ?? null;
              onClose();
            }}
            onBack={() => {
              setOfferFor(null);
              moveFocus('.am-offer');
            }}
            onClose={onClose}
          />
        </div>
      )}
      {view && !composing && (
        <div className="am-inner">
          <div className="am-top">
            <p className="am-kicker">아티스트 정보</p>
            <button
              type="button"
              className="am-close"
              aria-label="닫기"
              onClick={onClose}
            >
              <Icon
                name="close"
                size={18}
              />
            </button>
          </div>

          {failure?.kind === 'gone' ? (
            <div className="am-gone">
              <h2
                id={`${ids}-title`}
                tabIndex={-1}
              >
                {failure.message}
              </h2>
              <p>관심 아티스트에 저장했다면 목록에서 빠져요. 다시 추천받으면 지금 볼 수 있는 아티스트만 나와요.</p>
              <button
                type="button"
                className="secondary"
                onClick={onClose}
              >
                닫기
              </button>
            </div>
          ) : (
            <>
              {/* 머리: 사진·이름·배지, 공연 형태, 장르 */}
              <div className="am-head">
                <span
                  className="am-avatar"
                  aria-hidden="true"
                >
                  {image ? (
                    <img
                      src={image}
                      alt=""
                      onError={() => setImageFailed(true)}
                    />
                  ) : (
                    view.initial
                  )}
                </span>
                <div>
                  <p className="am-name">
                    <span id={`${ids}-title`}>{view.name}</span>
                    <VerifiedBadge
                      badgeItems={view.badge.badgeItems}
                      listItems={view.badge.listItems}
                      size={20}
                    />
                  </p>
                  {status === 'ready' && view.sub && <p className="am-sub">{view.sub}</p>}
                  {view.genres.length > 0 && (
                    <ul
                      className="am-genres"
                      aria-label="장르"
                    >
                      {view.genres.map((code) => (
                        <li key={code}>
                          <span
                            className="am-genre-dot"
                            // 매칭 화면 밖(마이페이지)에서도 열리므로 CSS 변수 대신 장르 색표에서 바로 씀
                            style={{ background: GENRE_COLORS[code] }}
                            aria-hidden="true"
                          />
                          {genreShortName(code)}
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
              </div>

              {(save || offer) && (
                <div className="am-actions">
                  {offer && (
                    <button
                      type="button"
                      className="primary am-offer"
                      onClick={() => {
                        setOfferFor(view.artistId);
                        moveFocus('.oc-title, .oc-done');
                      }}
                    >
                      섭외 요청 보내기
                    </button>
                  )}
                  {save && (
                    <button
                      type="button"
                      className="am-save"
                      aria-pressed={save.saved}
                      disabled={save.pending}
                      onClick={save.onToggle}
                    >
                      <Icon
                        name="bookmark"
                        size={16}
                      />
                      {save.saved ? '관심 아티스트에 저장됨' : '관심 아티스트에 저장'}
                    </button>
                  )}
                </div>
              )}

              {status === 'loading' && (
                <div
                  className="am-loading"
                  role="status"
                >
                  <span className="am-bar" />
                  <span className="am-bar" />
                  <span className="am-bar is-short" />
                  <p>프로필을 불러오는 중이에요.</p>
                </div>
              )}

              {failure && (
                <div
                  className="am-error"
                  role="alert"
                >
                  <p>{failure.message}</p>
                  {failure.kind === 'retry' && (
                    <button
                      type="button"
                      className="secondary"
                      onClick={onRetry}
                    >
                      다시 시도
                    </button>
                  )}
                </div>
              )}

              {status === 'ready' && view.noProfile && (
                <p className="am-box">소개, 장르, 공연 가능 지역, 출연료는 아티스트가 프로필을 채운 뒤에 보여요.</p>
              )}

              {status === 'ready' && !view.noProfile && (
                <>
                  <section className="am-section">
                    <h3>소개</h3>
                    <p className="am-bio">{view.bio ?? '소개를 아직 적지 않았어요.'}</p>
                  </section>
                  <section className="am-section">
                    <h3>공연 정보</h3>
                    <dl className="am-meta">
                      {view.meta.map(([label, value]) => (
                        <div key={label}>
                          <dt>{label}</dt>
                          <dd>{value}</dd>
                        </div>
                      ))}
                    </dl>
                  </section>
                </>
              )}

              {/* 확인 항목: 추천 응답의 Trust Profile (프로필을 읽지 못해도 보임) */}
              <section className="am-section">
                <h3>확인 항목</h3>
                {view.checks.length > 0 ? (
                  <ul className="am-checks">
                    {view.checks.map((check) => (
                      <li
                        key={check.label}
                        className={check.lights ? 'is-lit' : undefined}
                      >
                        <Icon
                          name="check"
                          size={16}
                        />
                        {check.label}
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className="am-muted">아직 확인된 항목이 없어요</p>
                )}
                <ul className="am-trust">
                  <li>{view.reliability}</li>
                  <li>{view.activity}</li>
                  {view.risks.map((text) => (
                    <li
                      key={text}
                      className="is-risk"
                    >
                      {text}
                    </li>
                  ))}
                </ul>
                {showTrustLink && trustPath && (
                  <a
                    className="am-link"
                    href={trustPath}
                    onClick={(event) => {
                      openInApp(event, trustPath);
                      if (event.defaultPrevented) onClose();
                    }}
                  >
                    확인 항목 자세히 보기
                  </a>
                )}
              </section>

              <p className="am-foot">
                출연료는 행사 관계자에게만 보여요. 이 창은 아티스트 한 명의 정보만 보여 주고 다른 후보와 비교하지 않아요.
              </p>
            </>
          )}
        </div>
      )}
    </dialog>
  );
}
