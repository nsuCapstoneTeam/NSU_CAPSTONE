import { useEffect, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createArtistProfileApi } from './artist-profile-api.js';

const api = createArtistProfileApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

// 결과 카드에 보이는 아티스트의 프로필 (NSU-90). 아티스트마다 한 번만 부르고, 이 목록이 사는 동안 기억한다
// (새로 추천받으면 목록이 새로 그려져 다시 부른다). 실패해도 카드는 기본 색으로 그대로 보인다
// 아티스트 정보 모달(NSU-260)도 이 값을 쓰고, 실패했으면 retry(artistId)로 다시 부른다
// artistIds: 지금 보이는 카드의 아티스트 ID들
// 반환: { profiles: { [artistId]: { status: 'loading' | 'ready' | 'error', profile?, error? } }, retry }
export function useArtistProfiles(artistIds) {
  const [profiles, setProfiles] = useState({});
  const requested = useRef(new Set());
  const mounted = useRef(true);
  const key = [...new Set(artistIds.filter((id) => typeof id === 'string' && id))].join(',');

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  useEffect(() => {
    const fresh = (key ? key.split(',') : []).filter((id) => !requested.current.has(id));
    if (fresh.length === 0) return;
    fresh.forEach((id) => requested.current.add(id));
    setProfiles((prev) => ({ ...prev, ...Object.fromEntries(fresh.map((id) => [id, { status: 'loading' }])) }));
    for (const id of fresh) load(id);
  }, [key]);

  function load(id) {
    const settle = (value) => mounted.current && setProfiles((prev) => ({ ...prev, [id]: value }));
    api.getProfile(id).then(
      (profile) => settle({ status: 'ready', profile }),
      (error) => settle({ status: 'error', error }),
    );
  }
  // 실패한 프로필 다시 읽기 (읽는 중이거나 이미 받은 것은 그대로)
  function retry(id) {
    if (!id || profiles[id]?.status !== 'error') return;
    setProfiles((prev) => ({ ...prev, [id]: { status: 'loading' } }));
    load(id);
  }

  return { profiles, retry };
}
