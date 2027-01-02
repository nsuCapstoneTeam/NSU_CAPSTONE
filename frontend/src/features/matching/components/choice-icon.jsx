import { choiceIcon } from '../condition-style.js';

// 선택지 선 아이콘 (NSU-277). 색은 글자색(currentColor)을 따르고, 꾸밈이라 화면 읽기에서 숨긴다
export default function ChoiceIcon({ code, size = 32, className = '' }) {
  const icon = choiceIcon(code);
  if (!icon) return null;
  return (
    <svg
      className={`mf-icon ${className}`.trim()}
      width={size}
      height={size}
      viewBox="0 0 32 32"
      aria-hidden="true"
      focusable="false"
    >
      <path
        d={icon.d}
        transform={icon.rotate ? 'rotate(-35 16 16) translate(16 16) scale(1.15) translate(-16 -16)' : undefined}
      />
    </svg>
  );
}
