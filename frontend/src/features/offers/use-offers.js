// 섭외 건 목록 읽기 (NSU-265)
// 아티스트: 행사 상세는 그 행사와의 것만(eventId), 마이페이지 섭외 요청 탭은 전부(내 섭외 건, §3.2)
// 행사 관계자: 내 행사 카드에서 그 행사의 섭외 건 전부(forEvent, §3.1)
// 늦게 온 앞 요청의 응답은 버림. 다시 읽는 동안·실패한 뒤에도 앞서 받은 목록은 둠
import { useCallback, useEffect, useRef, useState } from 'react';
import { applyResult, listErrorOf } from './offers.js';

// enabled: 읽을지. eventId: 그 행사와의 것만. forEvent: 행사 관계자가 그 행사의 섭외 건을 읽음
export function useOffers({ api, enabled = true, eventId = null, forEvent = false }) {
  // status: 'idle' | 'loading' | 'ready' | 'error'
  const [state, setState] = useState({ status: 'idle', items: [], error: '' });
  const seq = useRef(0);

  const reload = useCallback(() => {
    if (!enabled) return Promise.resolve();
    const mine = (seq.current += 1);
    setState((s) => ({ ...s, status: s.status === 'ready' ? 'ready' : 'loading', error: '' }));
    const loading = forEvent ? api.listForEvent(eventId) : api.listMine(eventId ? { eventId } : {});
    return loading.then(
      (items) => {
        if (mine === seq.current) setState({ status: 'ready', items, error: '' });
      },
      (error) => {
        if (mine === seq.current) setState((s) => ({ ...s, status: 'error', error: listErrorOf(error) }));
      },
    );
  }, [api, enabled, eventId, forEvent]);

  // 성공한 보내기·취소·거절을 바로 반영 (offers.js applyResult). 그 전에 보낸 목록 읽기의 응답은 옛 상태라 버림
  const apply = useCallback((change) => {
    seq.current += 1;
    setState((s) => ({ ...s, items: applyResult(s.items, change) }));
  }, []);

  // 화면을 떠나면 늦게 온 응답을 버림
  useEffect(() => () => {
    seq.current += 1;
  }, []);

  return { ...state, reload, apply };
}
