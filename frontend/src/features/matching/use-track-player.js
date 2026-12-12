import { useCallback, useEffect, useRef, useState } from 'react';

// 아티스트 매칭 결과 카드의 재생기 (NSU-90, NSU-111 재생기를 다시 씀). 한 번에 한 곡만 재생합니다.
// - url이 있으면 <audio>로 재생 (재생 주소 API가 생기면, 계약 02 §2.5·NSU-219)
// - 없으면 그 곡의 BPM과 박자(16칸)를 짧은 소리로 들려줌 (체험 모드, song-preview.js)
// track 모양: { key, duration(초), url?, bpm?, beats? }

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

export default function useTrackPlayer() {
  // key: 재생 중이거나 멈춘 곡, playing: 소리가 나는 중인지, position: 재생 위치(초)
  const [state, setState] = useState({ key: null, playing: false, position: 0, duration: 0 });
  const trackRef = useRef(null);
  const audioRef = useRef(null);
  const ctxRef = useRef(null);
  const analyserRef = useRef(null); // 박자 소리의 크기를 재는 분석기 (화면의 음파가 소리에 맞춰 움직이게)
  const samplesRef = useRef(null);
  const beatRef = useRef(null); // { timer, startedAt, offset }
  const voicesRef = useRef(new Set()); // 미리 예약해 두고 아직 끝나지 않은 박자 소리 (멈출 때 함께 끈다)
  const tickRef = useRef(null);

  // 지금 재생 위치(초)
  const currentPosition = useCallback(() => {
    const track = trackRef.current;
    if (!track) return 0;
    if (track.url) return audioRef.current?.currentTime || 0;
    const beat = beatRef.current;
    if (!beat) return state.position;
    return beat.offset + (ctxRef.current.currentTime - beat.startedAt);
  }, [state.position]);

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
      const position = Math.min(track.duration, currentPosition());
      if (position >= track.duration) {
        silence();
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

  // track을 at초 위치부터 재생
  const play = useCallback(
    (track, at = 0) => {
      silence();
      trackRef.current = track;
      const position = Math.min(Math.max(0, at), Math.max(0, track.duration - 0.5));
      setState({ key: track.key, playing: true, position, duration: track.duration });
      if (track.url) {
        if (!audioRef.current) audioRef.current = new Audio();
        const audio = audioRef.current;
        if (audio.src !== track.url) audio.src = track.url;
        audio.currentTime = position;
        // 재생이 거부되면 멈춤으로 표시. 다른 곡으로 바꾸면서 끊긴 경우(AbortError)나
        // 이미 다른 곡을 재생 중이면 지금 상태를 덮어쓰지 않음
        audio.play().catch((err) => {
          if (err?.name === 'AbortError' || trackRef.current !== track) return;
          silence();
          setState((s) => ({ ...s, playing: false }));
        });
      } else if (!startBeats(track, position)) {
        setState((s) => ({ ...s, playing: false }));
        return;
      }
      startTicking();
    },
    [silence, startBeats, startTicking],
  );

  // 멈춤 (위치는 그대로 기억)
  const pause = useCallback(() => {
    const position = currentPosition();
    silence();
    setState((s) => ({ ...s, playing: false, position }));
  }, [currentPosition, silence]);

  // 재생/멈춤 전환. 같은 곡이면 멈춘 자리부터, 다른 곡이면 처음부터
  const toggle = useCallback(
    (track) => {
      if (state.key === track.key && state.playing) pause();
      else play(track, state.key === track.key ? state.position : 0);
    },
    [pause, play, state.key, state.playing, state.position],
  );

  // 지금 들리는 소리의 크기 (0~1). 박자 소리를 재생할 때만 재고, 음원(url)이나 멈춘 동안은 0
  // 음원은 다른 주소에서 오면 분석할 수 없어서(CORS) 재지 않는다
  const level = useCallback(() => {
    const analyser = analyserRef.current;
    if (!analyser || !beatRef.current) return 0;
    const samples = samplesRef.current;
    analyser.getByteTimeDomainData(samples);
    let peak = 0;
    for (const value of samples) peak = Math.max(peak, Math.abs(value - 128));
    return peak / 128;
  }, []);

  // 멈추고 곡 선택도 지움 (새로 추천받을 때 등)
  const stop = useCallback(() => {
    silence();
    trackRef.current = null;
    setState({ key: null, playing: false, position: 0, duration: 0 });
  }, [silence]);

  // 화면을 떠나면 소리를 끔
  useEffect(
    () => () => {
      silence();
      ctxRef.current?.close?.();
      // 닫힌 장치를 다시 쓰지 않도록 비운다 (다음에 재생할 때 새로 만든다)
      ctxRef.current = null;
      analyserRef.current = null;
    },
    [silence],
  );

  return { ...state, play, pause, toggle, stop, level };
}
