// The Rust side of Mero, as the window sees it. Keep in step with src-tauri/src/{commands,library,home}.rs.
import { invoke } from "@tauri-apps/api/core";

export interface Song {
  id: string;
  title: string;
  artist: string;
  album: string;
  durationSec: number;
  thumbnailUrl: string | null;
}

/** A newer Mero that is downloaded and waiting to be installed. */
export interface UpdateReady { version: string; size: number; notes: string | null }

export type ItemKind = "song" | "album" | "artist" | "playlist";

/** One page of search results; `continuation` asks for the next (null on the last). */
export interface SearchPage { items: SearchItem[]; continuation: string | null }

export interface Show { feed: string; title: string; author: string; thumbnailUrl: string | null }
export interface EpisodeRow { song: Song; publishedAt: number | null }

export interface SearchItem {
  kind: ItemKind;
  id: string;
  title: string;
  subtitle: string;
  thumbnailUrl: string | null;
  song: Song | null;
}

export interface Shelf {
  title: string;
  items: SearchItem[];
}

export interface ArtistPage {
  id: string;
  name: string;
  description: string | null;
  subscribers: string | null;
  thumbnailUrl: string | null;
  topSongs: Song[];
  shelves: Shelf[];
}

export interface CollectionPage {
  id: string;
  title: string;
  subtitle: string;
  thumbnailUrl: string | null;
  songs: Song[];
}

export interface Lyrics {
  lines: { atMs: number; text: string }[];
  synced: boolean;
  source: string;
}

export type Repeat = "off" | "all" | "one";

export interface PlayerState {
  status: "idle" | "loading" | "playing" | "paused" | "failed";
  song: Song | null;
  positionMs: number;
  atMs: number;
  durationMs: number;
  error: string | null;
  shuffle: boolean;
  repeat: Repeat;
  volume: number;
  speed: number;
  elsewhere: boolean;
  sleepUntilMs: number | null;
  sleepAfterTrack: boolean;
}

/** What another device of this Mero ID plays: where the song was at `atMs`, like the player's own state. */
export interface Device {
  id: number;
  name: string;
  video: string;
  title: string;
  artist: string;
  thumbnailUrl: string | null;
  status: "playing" | "paused";
  positionMs: number;
  atMs: number;
  durationMs: number;
  speed: number;
}

export interface QueueState {
  songs: Song[];
  index: number | null;
  /** Songs Mero added (autoplay, a mix): these can be marked "not interested". */
  suggested: string[];
}

export interface PlaylistCard {
  id: string;
  kind: "playlist" | "smart";
  name: string;
  description: string | null;
  count: number;
  art: string[];
  cover: string | null;
  group: boolean;
  createdAt: number;
}

export interface Overview {
  likedIds: string[];
  keptIds: string[];
  playlists: PlaylistCard[];
  /** Song id to the ids of the person's own playlists it is in. */
  inPlaylists: Record<string, string[]>;
  /** Songs, Liked, Recent, Most played, Downloads, On this PC. */
  counts: [number, number, number, number, number, number];
}

export type Source =
  | { kind: "all" | "liked" | "recent" | "most" | "downloads" | "local" }
  | { kind: "playlist" | "smart"; id: string };

export interface TasteNow {
  name: string;
  mixCovers: string[];
  mixArtists: string[];
  recent: Song[];
  heavy: Song[];
  liked: Song[];
  mixes: { artist: string; seed: Song }[];
  rediscover: Song[];
}

export type Linked = { kind: "song"; song: Song } | { kind: "playlist"; id: string };

export type Settings = Partial<Record<"theme_mode" | "accent" | "player_variant" | "close_to_tray" | "display_name" | "glass" | "eq_on" | "eqmatch" | "norm" | "silence" | "stream_codec" | "download_codec" | "quality" | "infinite" | "autopause" | "resumeafter" | "output_device" | "no_metered", string> & { lyrics_scale: number; speed: number; crossfeed: number }>;

const call = <T>(command: string, args?: Record<string, unknown>) => invoke<T>(command, args);

/** A song as people share it: Mero's own short link (a preview with its name and cover; whoever has no Mero lands in YouTube Music). */
export const songLink = (id: string) => `https://meroapp.pages.dev/s/${id}`;

export interface EqBand { freq: number; gain: number; q: number }
/** `device` is whose profile this is; null is the one every output shares. */
export interface EqProfile { device: string | null; own: boolean; bands: EqBand[]; preamp: number; preset: string }

export const api = {
  player: () => call<PlayerState>("player"),
  queue: () => call<QueueState>("queue"),
  play: (songs: Song[], start = 0, shuffle?: boolean) => call<void>("play", { songs, start, shuffle }),
  playSimilar: (song: Song) => call<void>("play_similar", { song }),
  playNext: (song: Song) => call<void>("play_next", { song }),
  addToQueue: (songs: Song[]) => call<void>("add_to_queue", { songs }),
  jumpTo: (item: number) => call<void>("jump_to", { item }),
  removeFromQueue: (item: number) => call<void>("remove_from_queue", { item }),
  moveInQueue: (from: number, to: number) => call<void>("move_in_queue", { from, to }),
  toggle: () => call<void>("toggle"),
  next: () => call<void>("next"),
  previous: () => call<void>("previous"),
  retry: () => call<void>("retry"),
  seek: (ms: number) => call<void>("seek", { ms: Math.round(ms) }),
  setVolume: (volume: number) => call<void>("set_volume", { volume }),
  setShuffle: (on: boolean) => call<void>("set_shuffle", { on }),
  setRepeat: (repeat: Repeat) => call<void>("set_repeat", { repeat }),
  setSleep: (minutes: number | null, afterTrack: boolean) => call<void>("set_sleep", { minutes, afterTrack }),
  clearUpcoming: () => call<void>("clear_upcoming"),
  setSpeed: (speed: number) => call<void>("set_speed", { speed }),
  outputDevices: () => call<string[]>("output_devices"),
  setOutputDevice: (name: string | null) => call<void>("set_output_device", { name }),
  autoPreamp: (bands: EqBand[]) => call<number>("auto_preamp", { bands }),
  setEq: (bands: EqBand[], preamp: number, preset: string, device: string | null) => call<void>("set_eq", { bands, preamp, preset, device }),
  eqProfile: (device: string | null) => call<EqProfile>("eq_profile", { device }),
  forgetEqProfile: (device: string) => call<void>("forget_eq_profile", { device }),
  eqSpectrum: () => call<number[]>("eq_spectrum"),

  search: (query: string, kind: ItemKind) => call<SearchItem[]>("search", { query, kind }),
  searchPage: (query: string, kind: ItemKind, continuation: string | null) => call<SearchPage>("search_page", { query, kind, continuation }),
  podcastSearch: (term: string) => call<Show[]>("podcast_search", { term }),
  podcastEpisodes: (feed: string) => call<EpisodeRow[]>("podcast_episodes", { feed }),
  suggest: (input: string) => call<string[]>("suggest", { input }),
  radio: (videoId: string) => call<Song[]>("radio", { videoId }),
  artist: (id: string) => call<ArtistPage>("artist", { id }),
  album: (id: string) => call<CollectionPage>("album", { id }),
  playlist: (id: string) => call<CollectionPage>("playlist", { id }),
  openLink: (text: string) => call<Linked | null>("open_link", { text }),
  lyrics: (song: Song) => call<Lyrics>("lyrics", { song }),
  searchLyrics: (song: Song, query: string) => call<Lyrics>("search_lyrics", { song, query }),
  settings: () => call<Settings>("settings"),
  setSetting: (key: keyof Settings, value: string | number) => call<void>("set_setting", { key, value }),

  library: () => call<Overview>("library"),
  songs: (source: Source) => call<Song[]>("songs", { source }),
  toggleLike: (song: Song) => call<boolean>("toggle_like", { song }),
  notInterested: (song: Song) => call<void>("not_interested", { song }),
  createPlaylist: (name: string, songs: Song[] = []) => call<string>("create_playlist", { name, songs }),
  renamePlaylist: (id: string, name: string) => call<void>("rename_playlist", { id, name }),
  describePlaylist: (id: string, text: string) => call<void>("describe_playlist", { id, text }),
  deletePlaylist: (id: string) => call<void>("delete_playlist", { id }),
  addToPlaylist: (id: string, songs: Song[]) => call<number>("add_to_playlist", { id, songs }),
  removeFromPlaylist: (id: string, songId: string) => call<void>("remove_from_playlist", { id, songId }),
  orderPlaylist: (id: string, songIds: string[]) => call<void>("order_playlist", { id, songIds }),
  createSmartPlaylist: (name: string, rule: string, minPlayCount: number, artistFilter: string) => call<string>("create_smart_playlist", { name, rule, minPlayCount, artistFilter }),
  deleteSmartPlaylist: (id: string) => call<void>("delete_smart_playlist", { id }),
  keep: (song: Song) => call<void>("keep", { song }),
  letGo: (id: string) => call<void>("let_go", { id }),
  importMusic: (folder: boolean) => call<number>("import_music", { folder }),
  removeLocal: (id: string) => call<void>("remove_local", { id }),
  chooseCover: (id: string) => call<boolean>("choose_cover", { id }),
  clearCover: (id: string) => call<void>("clear_cover", { id }),
  storage: () => call<{ cacheBytes: number; downloadBytes: number; folder: string | null }>("storage"),
  clearCache: () => call<void>("clear_cache"),
  removeDownloads: () => call<number>("remove_downloads"),
  chooseDownloadFolder: () => call<number | null>("choose_download_folder"),
  forgetDownloadFolder: () => call<void>("forget_download_folder"),
  saveBackup: (withRecovery: boolean) => call<boolean>("save_backup", { withRecovery }),
  restoreBackup: () => call<{ songs: number; playlists: number; plays: number; recovery: string | null } | null>("restore_backup"),
  backupFolder: () => call<string | null>("backup_folder"),
  chooseBackupFolder: () => call<boolean>("choose_backup_folder"),
  forgetBackupFolder: () => call<void>("forget_backup_folder"),
  spotifyImport: (link: string) => call<{ id: string; found: number; missing: string[]; capped: boolean }>("spotify_import", { link }),
  importEqProfile: () => call<{ name: string; gains: number[]; preamp: number } | null>("import_eq_profile"),

  idStatus: () => call<import("./Account").IdStatus>("id_status"),
  idSyncNow: () => call<void>("id_sync_now"),
  idTurnOn: () => call<void>("id_turn_on"),
  idTurnOff: () => call<void>("id_turn_off"),
  idSetCredentials: (username: string, pin: string) => call<void>("id_set_credentials", { username, pin }),
  idLogIn: (username: string, pin: string) => call<void>("id_log_in", { username, pin }),
  idResetPassword: (code: string, username: string, password: string) => call<void>("id_reset_password", { code, username, password }),
  idLogInCode: (code: string) => call<void>("id_log_in_code", { code }),
  idPhoneLogin: () => call<{ code: string; check: string; expires: number; qr: string }>("id_phone_login"),
  idPhoneLoginCancel: () => call<void>("id_phone_login_cancel"),
  idDevices: () => call<{ username: string | null; sessions: { id: number; name: string; seen: number; current: boolean }[] }>("id_devices"),
  idLogOutDevice: (session: number) => call<void>("id_log_out_device", { session }),
  idLogOutOthers: () => call<void>("id_log_out_others"),
  idRecoveryCode: () => call<string | null>("id_recovery_code"),

  friends: () => call<{ overview: import("./Friends").Overview | null; link: string | null; signedIn: boolean }>("friends"),
  devices: () => call<Device[]>("devices"),
  playHere: (id: number) => call<void>("play_here", { id }),
  friendAsk: (who: string) => call<boolean>("friend_ask", { who }),
  friendAccept: (id: number) => call<void>("friend_accept", { id }),
  friendRemove: (id: number) => call<void>("friend_remove", { id }),
  friendProfile: (name: string | undefined, share: boolean | undefined) => call<void>("friend_profile", { name, share }),
  /** The version GitHub offers, if it is newer than this one. */
  pendingUpdate: () => call<UpdateReady | null>("pending_update"),
  checkUpdate: () => call<UpdateReady | null>("check_update"),
  installUpdate: () => call<void>("install_update"),
  listenAsk: (host: number) => call<void>("listen_ask", { host }),
  listenAllow: (follower: number) => call<void>("listen_allow", { follower }),
  listenEnd: (other: number) => call<void>("listen_end", { other }),
  groupMake: (id: string) => call<string>("group_make", { id }),
  groupPreview: (link: string) => call<{ code: string; name: string; count: number } | null>("group_preview", { link }),
  groupJoin: (code: string) => call<string>("group_join", { code }),
  sharedPreview: (text: string) => call<{ name: string; count: number } | null>("shared_preview", { text }),
  sharedImport: (text: string) => call<string>("shared_import", { text }),
  shareLink: (name: string, songIds: string[], playlist: string | null) => call<string>("share_link", { name, songIds, playlist }),
  savePlaylistFile: (name: string, description: string | null, songs: Song[]) => call<boolean>("save_playlist_file", { name, description, songs }),
  openPlaylistFile: () => call<string | null>("open_playlist_file"),
  launchLink: () => call<string | null>("launch_link"),
  openFile: (path: string) => call<string | null>("open_file", { path }),
  groupLeave: (id: string) => call<void>("group_leave", { id }),
  groupSync: (id: string) => call<number>("group_sync", { id }),
  groupLink: (id: string) => call<string | null>("group_link", { id }),

  taste: () => call<TasteNow>("taste"),
  moreLike: () => call<{ seed: Song; songs: Song[] } | null>("more_like"),
  topPicks: () => call<Song[]>("top_picks"),
  youtubeHome: (fresh: boolean) => call<Shelf[]>("youtube_home", { fresh }),
  playYourMix: () => call<void>("play_your_mix"),
  playArtistMix: (seed: Song) => call<void>("play_artist_mix", { seed }),
  playMood: (query: string) => call<void>("play_mood", { query }),
  dailyMixes: () => call<{ name: string; artists: string[]; covers: string[]; seeds: Song[] }[]>("daily_mixes"),
  playDailyMix: (seeds: Song[]) => call<void>("play_daily_mix", { seeds }),
};

/** A failure from Rust is the words to show; anything else is said plainly. */
export const why = (e: unknown) => (typeof e === "string" ? e : e instanceof Error ? e.message : "Something went wrong.");
