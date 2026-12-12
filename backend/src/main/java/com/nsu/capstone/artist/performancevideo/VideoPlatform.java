package com.nsu.capstone.artist.performancevideo;

/** 받는 영상 플랫폼(17 §2.1). 응답의 {@code url}은 저장 값으로 만들고 호스트는 둘뿐이다(17 §3). */
enum VideoPlatform {
    YOUTUBE {
        @Override
        String url(String videoId, String vimeoHash) {
            return "https://www.youtube.com/watch?v=" + videoId;
        }
    },
    VIMEO {
        @Override
        String url(String videoId, String vimeoHash) {
            return vimeoHash == null
                    ? "https://vimeo.com/" + videoId
                    : "https://vimeo.com/" + videoId + "/" + vimeoHash;
        }
    };

    abstract String url(String videoId, String vimeoHash);
}
