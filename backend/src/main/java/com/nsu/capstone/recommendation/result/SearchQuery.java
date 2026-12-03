package com.nsu.capstone.recommendation.result;

/** AI에 보내도 되는 검색 문구. 생성자는 MappingGate만 부른다. 이 타입이 AiMusicSearch.search의 인자라서 관문을 거치지 않은 코드는 AI를 부를 수 없다. */
record SearchQuery(String text, int mappingVersion) {}
