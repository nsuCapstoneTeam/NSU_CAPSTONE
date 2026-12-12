import { useEffect, useRef, useState } from 'react';
import { AUTH_API_MODE } from '../auth/api/auth-api.js';
import { tokenStore } from '../auth/api/auth-token.js';
import { createArtistProfileApi } from './artist-profile-api.js';

const api = createArtistProfileApi({ mode: AUTH_API_MODE, authHeader: () => tokenStore.authHeader() });

// 결과 카드에 보이는 아티스트의 프로필 (NSU-90). 아티스트마다 한 번만 부르고, 이 목록이 사는 동안 기억한다
// (새로 추천받으면 목록이 새로 그려져 다시 부른다). 실패해도 카드는 기본 색으로 그대로 보인다
// artistIds: 지금 보이는 카드의 아티스트 ID들
// 반환: { [artistId]: { status: 'loading' | 'ready' | 'error', profile?, error? } }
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
    const settle = (id, value) => mounted.current && setProfiles((prev) => ({ ...prev, [id]: value }));
    for (const id of fresh) {
      api.getProfile(id).then(
        (profile) => settle(id, { status: 'ready', profile }),
        (error) => settle(id, { status: 'error', error }),
      );
    }
  }, [key]);

  return profiles;
}
