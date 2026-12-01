// 홈 03 구간(음악 매칭, NSU-188)의 예시 데이터. 실제 추천 결과가 아닙니다.
// 순위는 음악 유사도 하나로만 정합니다(서버 협의 012). 홈 03은 순위에 쓰는 정보만 보여 줍니다.
export const MATCHING_SAMPLE = {
  // 1위 곡의 음악 유사도 (0~100 변환 공식은 NSUAI-12에서 정함)
  similarity: 86,
  // 행사 관계자가 고른 음악 조건. [항목, 화면 이름, 영어 문구]
  // 화면 이름과 영어 문구는 Spring 매핑 v1과 같음 (docs/adr/recommendation_search_input/00_canonical_keyphrase.md, AI 검증 전)
  conditions: [
    ['행사 종류', '결혼식', 'for a wedding'],
    ['장르', '팝·대중가요, 발라드', 'pop or ballad'],
    ['분위기', '로맨틱한', 'romantic'],
    ['템포', '보통', 'mid-tempo'],
    ['보컬', '여성 보컬', 'with female vocals'],
  ],
  // 홈 03 음악 유사도 계기판의 '고른 키워드' 칩 (위 조건 중 화면 이름 예시)
  keywords: ['결혼식', '발라드', '로맨틱한', '여성 보컬'],
  // 위 조건으로 Spring이 만드는 검색 문구. 문장 틀: [분위기] [템포] [연주곡] [장르들] music [보컬] [for 행사 종류]
  keyphrase: 'romantic mid-tempo pop or ballad music with female vocals for a wedding',
  song: { title: '새벽의 정원', artist: '하늘색 밴드' },
};
