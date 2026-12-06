import { useEffect, useRef, useState } from "react";
import { RotateCw, SkipForward, Volume2, VolumeX } from "lucide-react";
import styles from "./wrapped.module.css";

const songs = [
  { file: "chill-cc0.mp3", title: "Chill · CC0", artist: "Alex McCulloch" },
  { file: "miracle.mp3", title: "Miracle", artist: "Benjamin Steer" },
  { file: "am-i-dreaming.mp3", title: "Am I Dreaming", artist: "Metro Boomin, A$AP Rocky, Roisee" },
  { file: "glimpse-of-us.mp3", title: "Glimpse of Us", artist: "Joji" },
  { file: "unsweetened-lemonade.mp3", title: "Unsweetened Lemonade", artist: "Amélie Farren" },
];

export function WrappedSoundtrack() {
  const audio = useRef<HTMLAudioElement | null>(null);
  const index = useRef(0);
  const wanted = useRef(true);
  const playAttempt = useRef(0);
  const [selected, setSelected] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [failed, setFailed] = useState(false);
  const [retrying, setRetrying] = useState(false);

  function play(player: HTMLAudioElement) {
    if (document.hidden || !wanted.current) return;
    const attempt = ++playAttempt.current;
    void player.play().catch(() => {
      // Browsers that require a separate audio gesture retain a usable play control.
      if (audio.current === player && attempt === playAttempt.current) {
        setPlaying(false);
        setRetrying(false);
        setFailed(Boolean(player.error));
      }
    });
  }
  function next() {
    const player = audio.current;
    if (!player) return;
    index.current = (index.current + 1) % songs.length;
    setSelected(index.current);
    setFailed(false);
    setRetrying(false);
    player.src = "/wrapped-audio/" + songs[index.current].file;
    player.load();
    play(player);
  }
  useEffect(() => {
    const player = new Audio("/wrapped-audio/" + songs[0].file);
    audio.current = player;
    player.volume = .35;
    player.preload = "metadata";
    const onPlay = () => { setPlaying(true); setFailed(false); setRetrying(false); };
    const onPause = () => setPlaying(false);
    const onError = () => {
      if (player.error) { setPlaying(false); setFailed(true); setRetrying(false); }
    };
    const onEnded = () => next();
    const onVisibility = () => { if (document.hidden) player.pause(); else play(player); };
    const onPageHide = () => player.pause();
    player.addEventListener("playing", onPlay);
    player.addEventListener("pause", onPause);
    player.addEventListener("error", onError);
    player.addEventListener("ended", onEnded);
    document.addEventListener("visibilitychange", onVisibility);
    window.addEventListener("pagehide", onPageHide);
    window.addEventListener("pageshow", onVisibility);
    play(player);
    return () => {
      audio.current = null;
      player.removeEventListener("playing", onPlay);
      player.removeEventListener("pause", onPause);
      player.removeEventListener("error", onError);
      player.removeEventListener("ended", onEnded);
      document.removeEventListener("visibilitychange", onVisibility);
      window.removeEventListener("pagehide", onPageHide);
      window.removeEventListener("pageshow", onVisibility);
      player.pause();
      player.removeAttribute("src");
      player.load();
    };
  }, []);
  const song = songs[selected];
  const action = playing ? "Mute soundtrack" : retrying ? "Retrying soundtrack" : failed ? "Retry soundtrack" : "Play soundtrack";
  const Icon = playing ? Volume2 : failed || retrying ? RotateCw : VolumeX;
  const status = retrying ? `Retrying soundtrack: ${song.title}`
    : failed ? "Soundtrack unavailable. Retry this track or choose the next song."
    : `${playing ? "Playing" : "Paused"}: ${song.title} by ${song.artist}`;
  return <div className={styles.soundtrack} role="group" aria-label="Wrapped soundtrack" data-playing={playing} data-failed={failed}>
    <span className={styles.soundtrackName} title={`${song.title} · ${song.artist}`}>{retrying ? "Retrying track" : failed ? "Track unavailable" : song.title}</span>
    <button type="button" aria-label={action} aria-disabled={retrying}
      title={`${action} · ${song.title} · ${song.artist}`}
      onClick={() => {
        const player = audio.current;
        if (!player || retrying) return;
        wanted.current = !playing;
        if (playing) {
          player.pause();
        } else {
          if (player.error) {
            setRetrying(true);
            player.load();
          }
          play(player);
        }
      }}><Icon size={18} aria-hidden /></button>
    <button type="button" aria-label="Next song" title="Next song" onClick={next}><SkipForward size={18} aria-hidden /></button>
    <span className={styles.sr} role="status">{status}</span>
  </div>;
}
