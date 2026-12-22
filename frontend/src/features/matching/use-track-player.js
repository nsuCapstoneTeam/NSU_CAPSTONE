import { useCallback, useEffect, useRef, useState } from 'react';
import { isFresh, playbackErrorOf } from './instant-playback.js';
import { playbackPulse } from './music-motion.js';

// 아티스트 매칭 결과 카드의 재생기 (NSU-90, NSU-111 재생기를 다시 씀). 한 번에 한 곡만 재생합니다.
// - loadUrl이 있으면 재생할 때 원본 재생 주소를 받아 <audio>로 재생 (서버 모드, 계약 02 §8.6, NSU-267)
//   받은 주소는 이 재생기의 <audio>에만 넣고 저장하지 않음. 만료 5초 전까지는 멈췄다 이어 들을 때 다시 씀
//   재생 중 끊기면(만료·자격 증명 교체) 주소를 한 번 다시 받아 그 자리부터 이어서 재생 (§2.5)
// - url이 있으면 그 주소를 바로 <audio>로 재생
// - 둘 다 없으면 그 곡의 BPM과 박자(16칸)를 짧은 소리로 들려줌 (체험 모드, song-preview.js)
// track 모양: { key, duration(초), loadUrl?: () => Promise<{ url, expiresAt, availability }>, url?, bpm?, beats? }

const LOOKAHEAD = 0.12; // 박자 소리를 미리 예약해 두는 시간(초)
const TICK_MS = 200; // 재생 위치를 화면에 반영하는 간격

// 짧은 박자 소리 하나 (accent: 마디의 첫 박 등 강한 박). out: 소리를 보낼 곳 (분석기)
// 예약한 소리(oscillator)를 돌려줘서 멈출 때 끌 수 있게 한다
function click(ctx, out, time, accent) {
  const osc = ctx.createOscillator();
  const gain = ctx.createGain();
  osc.frequency.value = accent ? 880 : 620;
  gain.gain.setValueAtTime(0.0001, time);
  gain.gain.exponentialRampToValueAtTime(accent ? 0.35 : 0.2, time + 0.005);
  gain.gain.exponentialRampToValueAtTime(0.0001, time + 0.08);
  osc.connect(gain).connect(out);
  osc.start(time);
  osc.stop(time + 0.1);
  return osc;
}

const usesAudio = (track) => Boolean(track?.url || track?.loadUrl);

export default function useTrackPlayer() {
  // key: 재생 중이거나 멈춘 곡, playing: 소리가 나는 중인지(주소를 받는 중 포함), position: 재생 위치(초)
  // loading: 재생 주소를 받는 중, error: { key, text } 재생 실패 안내, revised: 음원이 바뀐 곡의 key 목록 (MUSIC_REVISED)
  const [state, setState] = useState({ key: null, playing: false, position: 0, duration: 0, loading: false, error: null, revised: [] });
  const trackRef = useRef(null);
  const audioRef = useRef(null);
  const ctxRef = useRef(null);
  const analyserRef = useRef(null); // 박자 소리의 크기를 재는 분석기 (화면의 음파가 소리에 맞춰 움직이게)
  const samplesRef = useRef(null);
  const beatRef = useRef(null); // { timer, startedAt, offset }
  const voicesRef = useRef(new Set()); // 미리 예약해 두고 아직 끝나지 않은 박자 소리 (멈출 때 함께 끈다)
  const tickRef = useRef(null);
  // 서버 모드: 지금 <audio>에 넣은 주소의 곡과 만료 시각, 파일에서 읽은 곡 길이, 주소 받기 순번(멈추거나 다른 곡이면 늦은 응답을 버림)
  const sourceRef = useRef(null);
  const durationsRef = useRef(new Map());
  const loadSeqRef = useRef(0);
  const loadingRef = useRef(false);
  // 재생 중 끊겨 주소를 다시 받은 곡 (한 번만 다시 받고, 또 끊기면 안내)
  const retriedRef = useRef(null);
  const positionRef = useRef(0);
  const playRef = useRef(null);
  // 사용자가 지금 듣고 싶어 하는지. 멈춤·끝남·실패 뒤에는 false라 그 뒤의 오류 이벤트로 다시 재생하지 않음
  const wantsPlayRef = useRef(false);

  const durationOf = (track) => durationsRef.current.get(track.key) ?? track.duration;

  // 지금 재생 위치(초)
  const currentPosition = useCallback(() => {
    const track = trackRef.current;
    if (!track) return 0;
    if (usesAudio(track)) return loadingRef.current ? positionRef.current : audioRef.current?.currentTime || 0;
    const beat = beatRef.current;
    if (!beat) return positionRef.current;
    return beat.offset + (ctxRef.current.currentTime - beat.startedAt);
  }, []);

  // 모든 소리를 멈춤 (위치는 호출한 쪽에서 정함). 미리 예약한 박자 소리(최대 LOOKAHEAD초 앞)도 바로 끈다
  const silence = useCallback(() => {
    audioRef.current?.pause();
    if (beatRef.current) {
      clearInterval(beatRef.current.timer);
      beatRef.current = null;
    }
    for (const osc of voicesRef.current) {
      osc.onended = null;
      try {
        osc.stop();
        osc.disconnect();
      } catch {
        // 이미 끝났거나 닫힌 소리는 그대로 둔다
      }
    }
    voicesRef.current.clear();
    clearInterval(tickRef.current);
  }, []);

  // 재생 위치를 주기적으로 화면에 반영하고, 끝까지 가면 멈춤
  const startTicking = useCallback(() => {
    clearInterval(tickRef.current);
    tickRef.current = setInterval(() => {
      const track = trackRef.current;
      if (!track) return;
      const duration = durationsRef.current.get(track.key) ?? track.duration;
      const position = Math.min(duration, currentPosition());
      positionRef.current = position;
      if (position >= duration) {
        wantsPlayRef.current = false;
        silence();
        positionRef.current = 0;
        setState((s) => ({ ...s, playing: false, position: 0 }));
        return;
      }
      setState((s) => ({ ...s, position }));
    }, TICK_MS);
  }, [currentPosition, silence]);

  // 박자 소리 재생 시작 (offset초 위치부터)
  const startBeats = useCallback((track, offset) => {
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtx) return false;
    if (!ctxRef.current) ctxRef.current = new AudioCtx();
    const ctx = ctxRef.current;
    ctx.resume?.();
    if (!analyserRef.current) {
      const analyser = ctx.createAnalyser();
      analyser.fftSize = 256;
      analyser.smoothingTimeConstant = 0.6;
      analyser.connect(ctx.destination);
      analyserRef.current = analyser;
      samplesRef.current = new Uint8Array(analyser.fftSize);
    }
    const out = analyserRef.current;
    const step = 60 / track.bpm / 4; // 16칸 중 한 칸의 길이
    let index = Math.ceil(offset / step);
    let next = ctx.currentTime + (index * step - offset);
    const schedule = () => {
      while (next < ctx.currentTime + LOOKAHEAD) {
        const cell = index % track.beats.length;
        if (track.beats[cell]) {
          const osc = click(ctx, out, next, cell % 4 === 0);
          voicesRef.current.add(osc);
          osc.onended = () => voicesRef.current.delete(osc);
        }
        next += step;
        index += 1;
      }
    };
    schedule();
    beatRef.current = { timer: setInterval(schedule, 25), startedAt: ctx.currentTime, offset };
    return true;
  }, []);

  // <audio>는 하나만 만들고, 길이·끝남·끊김을 여기서 받는다
  const audioElement = useCallback(() => {
    if (audioRef.current) return audioRef.current;
    const audio = new Audio();
    audio.preload = 'auto';
    // 원본 길이(56~60초)를 파일에서 읽어 진행 막대에 씀
    audio.addEventListener('loadedmetadata', () => {
      const track = trackRef.current;
      if (!track?.loadUrl || !Number.isFinite(audio.duration) || audio.duration <= 0) return;
      durationsRef.current.set(track.key, audio.duration);
      setState((s) => (s.key === track.key ? { ...s, duration: audio.duration } : s));
    });
    audio.addEventListener('ended', () => {
      wantsPlayRef.current = false;
      clearInterval(tickRef.current);
      positionRef.current = 0;
      setState((s) => ({ ...s, playing: false, position: 0 }));
    });
    // 재생 중 끊김: 주소가 만료됐거나 서버 자격 증명이 바뀐 경우. 주소를 한 번 다시 받아 그 자리부터 이어서 (§2.5)
    audio.addEventListener('error', () => {
      const track = trackRef.current;
      if (!track?.loadUrl || loadingRef.current || !audio.getAttribute('src')) return;
      // 멈춘 곡의 다운로드 오류 등 사용자가 듣고 있지 않을 때의 오류로는 다시 재생하지 않음.
      // 다만 그 주소는 버려서, 다음에 재생을 누르면 새 주소를 받게 함
      if (!wantsPlayRef.current) {
        sourceRef.current = null;
        return;
      }
      const at = audio.currentTime || positionRef.current;
      sourceRef.current = null;
      if (retriedRef.current !== track.key) {
        retriedRef.current = track.key;
        playRef.current?.(track, at, { retry: true });
        return;
      }
      wantsPlayRef.current = false;
      clearInterval(tickRef.current);
      setState((s) => ({ ...s, playing: false, loading: false, error: { key: track.key, text: '재생이 끊겼어요. 다시 눌러 주세요.' } }));
    });
    audioRef.current = audio;
    return audio;
  }, []);

  // 받은(또는 이미 넣은) 주소로 at초 위치부터 재생
  const startAudio = useCallback(
    (track, position) => {
      const audio = audioRef.current;
      audio.currentTime = position;
      // 재생이 거부되면 멈춤으로 표시. 다른 곡으로 바꾸면서 끊긴 경우(AbortError)나
      // 이미 다른 곡을 재생 중이면 지금 상태를 덮어쓰지 않음
      // 브라우저가 재생을 막으면(NotAllowedError 등) 카드에 안내
      audio.play().catch((err) => {
        if (err?.name === 'AbortError' || trackRef.current !== track) return;
        wantsPlayRef.current = false;
        silence();
        setState((s) => ({ ...s, playing: false, error: { key: track.key, text: '브라우저가 재생을 막았어요. 다시 눌러 주세요.' } }));
      });
      startTicking();
    },
    [silence, startTicking],
  );

  // track을 at초 위치부터 재생. retry: 끊겨서 주소를 다시 받는 재생 (사용자가 누른 재생이면 끊김 횟수를 새로 셈)
  const play = useCallback(
    (track, at = 0, { retry = false } = {}) => {
      silence();
      if (!retry) retriedRef.current = null;
      wantsPlayRef.current = true;
      trackRef.current = track;
      const seq = (loadSeqRef.current += 1);
      const position = Math.min(Math.max(0, at), Math.max(0, durationOf(track) - 0.5));
      positionRef.current = position;
      loadingRef.current = false;
      setState((s) => ({ ...s, key: track.key, playing: true, position, duration: durationOf(track), loading: false, error: null }));

      if (track.loadUrl) {
        const audio = audioElement();
        const source = sourceRef.current;
        if (source?.key === track.key && isFresh(source) && audio.getAttribute('src')) {
          startAudio(track, position);
          return;
        }
        loadingRef.current = true;
        setState((s) => ({ ...s, loading: true }));
        track.loadUrl().then(
          (next) => {
            if (loadSeqRef.current !== seq || trackRef.current !== track) return;
            loadingRef.current = false;
            sourceRef.current = { key: track.key, expiresAt: next.expiresAt };
            audio.src = next.url;
            const revised = next.availability === 'MUSIC_REVISED';
            setState((s) => ({
              ...s,
              loading: false,
              revised: revised && !s.revised.includes(track.key) ? [...s.revised, track.key] : s.revised,
            }));
            startAudio(track, position);
          },
          (error) => {
            if (loadSeqRef.current !== seq || trackRef.current !== track) return;
            loadingRef.current = false;
            wantsPlayRef.current = false;
            silence();
            setState((s) => ({ ...s, playing: false, loading: false, error: { key: track.key, text: playbackErrorOf(error) } }));
          },
        );
        return;
      }
      if (track.url) {
        const audio = audioElement();
        if (audio.src !== track.url) audio.src = track.url;
        startAudio(track, position);
        return;
      }
      if (!startBeats(track, position)) {
        setState((s) => ({ ...s, playing: false }));
        return;
      }
      startTicking();
    },
    // durationOf는 ref만 읽음
    [silence, startBeats, startTicking, startAudio, audioElement],
  );
  useEffect(() => {
    playRef.current = play;
  }, [play]);

  // 멈춤 (위치는 그대로 기억). 주소를 받는 중이면 그 응답은 버림
  const pause = useCallback(() => {
    const position = currentPosition();
    wantsPlayRef.current = false;
    loadSeqRef.current += 1;
    loadingRef.current = false;
    positionRef.current = position;
    silence();
    setState((s) => ({ ...s, playing: false, loading: false, position }));
  }, [currentPosition, silence]);

  // 재생/멈춤 전환. 같은 곡이면 멈춘 자리부터, 다른 곡이면 처음부터
  const toggle = useCallback(
    (track) => {
      if (state.key === track.key && state.playing) pause();
      else play(track, state.key === track.key ? state.position : 0);
    },
    [pause, play, state.key, state.playing, state.position],
  );

  // 지금 들리는 소리의 크기 (0~1). 박자 소리는 분석기로 재고, 멈춘 동안은 0
  // 음원(url·loadUrl)은 다른 주소에서 와 분석할 수 없어서(CORS) 재지 않고, 소리가 나는 동안
  // 재생 위치로 만든 박자 모양(playbackPulse)을 돌려준다 (NSU-269). 주소를 받는 중·불러오는 중·멈춤·끝남은 0
  const level = useCallback(() => {
    const track = trackRef.current;
    if (usesAudio(track)) {
      const audio = audioRef.current;
      if (!audio || loadingRef.current || audio.paused || audio.ended || audio.seeking || audio.readyState < 3) return 0;
      return playbackPulse(audio.currentTime);
    }
    const analyser = analyserRef.current;
    if (!analyser || !beatRef.current) return 0;
    const samples = samplesRef.current;
    analyser.getByteTimeDomainData(samples);
    let peak = 0;
    for (const value of samples) peak = Math.max(peak, Math.abs(value - 128));
    return peak / 128;
  }, []);

  // 멈추고 곡 선택도 지움 (새로 추천받을 때 등). 받은 주소도 버림
  const stop = useCallback(() => {
    wantsPlayRef.current = false;
    loadSeqRef.current += 1;
    loadingRef.current = false;
    silence();
    trackRef.current = null;
    sourceRef.current = null;
    positionRef.current = 0;
    setState({ key: null, playing: false, position: 0, duration: 0, loading: false, error: null, revised: [] });
  }, [silence]);

  // 화면을 떠나면 소리를 끄고, <audio>의 주소를 비움
  useEffect(
    () => () => {
      wantsPlayRef.current = false;
      loadSeqRef.current += 1;
      silence();
      const audio = audioRef.current;
      if (audio) {
        audio.removeAttribute('src');
        audio.load();
      }
      ctxRef.current?.close?.();
      // 닫힌 장치를 다시 쓰지 않도록 비운다 (다음에 재생할 때 새로 만든다)
      ctxRef.current = null;
      analyserRef.current = null;
    },
    [silence],
  );

  return { ...state, play, pause, toggle, stop, level };
}
