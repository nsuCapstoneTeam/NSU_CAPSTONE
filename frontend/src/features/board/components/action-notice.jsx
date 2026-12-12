// 게시판 안내 한 줄과, 필요하면 다음으로 갈 버튼 (NSU-264)
//   action: 'login' · 'profile' · 'identity' 이면 버튼을 붙임. 그 밖에는 문구만
//   alert: 방금 일어난 실패라 화면낭독기가 바로 읽게 함
const ACTION_LABELS = {
  login: '로그인하기',
  profile: '프로필 저장하러 가기',
  identity: '본인확인하러 가기',
};

export default function ActionNotice({ message, action, onAction, alert = false }) {
  const label = ACTION_LABELS[action];
  return (
    <div
      className={`board-notice${alert ? ' is-error' : ''}`}
      role={alert ? 'alert' : undefined}
    >
      <p>{message}</p>
      {label && onAction && (
        <button
          type="button"
          className="text-button"
          onClick={() => onAction(action)}
        >
          {label}
        </button>
      )}
    </div>
  );
}
