# 02 계약에 넣을 NSU-201 문장 초안 (#321 머지 뒤 반영)

> 이 파일은 #321(NSU-63)이 `docs/api/02_recommendation_trust_and_new_artist.md`를 고치는 동안 그 파일을 건드리지 않으려고 둔 초안이다. #321이 머지되면 아래 문장을 02에 옮기고 이 파일을 지운다.

## §1 후보 조건

- `AI_RECOMMENDATION_ENABLED`의 정의와 저장은 [13 AI 추천 설정 API](../13_ai_recommendation_settings.md) §6을 따른다. 후보 조회는 DB 뷰 `ai_recommendation_enabled_artists`를 같은 읽기 트랜잭션 안에서 읽는다.
- NSU-201 머지 전의 fail-closed 조각(`SELECT NULL::uuid WHERE FALSE`)은 이 뷰 참조로 바뀐다.

## §2.5 재생 주소

- 발급할 때마다 곡 아티스트가 지금 `AI_RECOMMENDATION_ENABLED`인지 본다(13 §6). 아니면 `404 MUSIC_NOT_FOUND`다. 끈 뒤에 이미 발급한 주소는 만료(최대 10분)까지 유효하다.

## §4.2 다시 보기

- 다시 볼 때 곡 아티스트가 지금 `AI_RECOMMENDATION_ENABLED`가 아니면(끄기, 동의 철회, 계정 정지, 쓸 수 있는 곡 없음) 그 곡을 빼고 `excludedCount`에 센다(13 §6).
