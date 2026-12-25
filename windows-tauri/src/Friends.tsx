// Friends: who is on Mero with you, what they play right now, and listening along together.
import { Copy, Headphones, Play, UserPlus, UsersThree, X } from "@phosphor-icons/react";
import { listen } from "@tauri-apps/api/event";
import { useEffect, useState } from "react";
import { toast } from "sonner";
import { create } from "zustand";
import { api } from "./api";
import { SetPin } from "./Account";
import { Button, Cover, Empty, IconButton, Section, ask, attempt } from "./parts";
import { go, playSimilar } from "./state";

export interface Presence { video: string; title: string; artist: string; thumb: string | null; dur: number; pos: number; playing: boolean; at: number }
export interface Person { id: number; name: string; username: string | null }
export interface Friend extends Person { sharing: boolean; presence: Presence | null }
export interface Overview {
  now: number;
  me: { code: string; name: string | null; username: string | null; share: boolean };
  friends: Friend[];
  incoming: Person[];
  outgoing: Person[];
  listenAsks: Person[];
  listeners: Person[];
  following: (Person & { state: "on" | "asked" }) | null;
}

/** The last word from the site, kept fresh by the app's 20-second look and by every change made here. */
export const useFriends = create<{ overview: Overview | null; link: string | null; signedIn: boolean }>(() => ({ overview: null, link: null, signedIn: false }));
const load = async () => useFriends.setState(await api.friends());
void listen<Overview>("friends", (e) => useFriends.setState({ overview: e.payload, signedIn: true }));
void listen("sync", () => void load());
void load().catch(() => {});

/** A friend counts as listening now when their last report was playing and recent. */
export const live = (o: Overview, f: Friend) => !!f.presence?.playing && o.now - f.presence.at < 75_000;

const lastLive = new Map<number, number>();
let looked = false;
/** Friends who have just started playing, each said once: not whoever plays already when Mero opens, nor a pause (less than half an hour), nor a friend listening together with you. The phone's FriendStarts. */
export function started(o: Overview): Friend[] {
  const playing = o.friends.filter((f) => live(o, f));
  const together = new Set([...o.listeners.map((l) => l.id), o.following?.id]);
  const fresh = playing.filter((f) => looked && !together.has(f.id) && !(o.now - (lastLive.get(f.id) ?? -Infinity) < 30 * 60_000));
  for (const f of playing) lastLive.set(f.id, o.now);
  looked = true;
  return fresh;
}

export const listenAlong = (f: Person) => attempt(api.listenAsk(f.id), `Asked ${f.name}. You'll start when they say yes.`);

/** Requests and listen asks waiting for an answer: the sidebar's badge. */
export const useWaiting = () => useFriends((s) => (s.overview ? s.overview.incoming.length + s.overview.listenAsks.length : 0));

const initial = (p: Person) => (p.name || p.username || "?").trim()[0]?.toUpperCase() ?? "?";
const handle = (p: Person) => (p.username ? `@${p.username}` : null);

function Avatar({ person, live: on }: { person: Person; live?: boolean }) {
  return <span className="avatar" data-live={on || undefined} aria-hidden>{initial(person)}</span>;
}

async function addFriend() {
  const who = await ask("Add a friend", "Their Mero username, or the friend link they sent you", "", "Send request");
  if (!who) return;
  await attempt(api.friendAsk(who).then((made) => toast(made ? "You're friends now" : "Request sent. They'll see it in Friends.")));
}

/** "Listening along with Asha": shown on top of Friends, and in the player bar. */
export function ListeningBanner() {
  const o = useFriends((s) => s.overview);
  if (!o?.following) return null;
  const f = o.following;
  const host = o.friends.find((x) => x.id === f.id);
  return (
    <div className="listen-banner" role="status">
      <Headphones size={22} weight="fill" />
      <span>{f.state === "on" ? <>Listening along with <b>{f.name}</b>{host?.presence && <i> · {host.presence.title}</i>}</> : <>Waiting for <b>{f.name}</b> to let you listen along</>}</span>
      <Button onClick={() => void attempt(api.listenEnd(f.id), "Stopped listening along")}>Stop</Button>
    </div>
  );
}

export function Friends() {
  const { overview: o, link, signedIn } = useFriends();
  const [name, setName] = useState("");
  const [naming, setNaming] = useState(false);
  useEffect(() => { void load(); }, []);
  useEffect(() => { if (o?.me.name) setName(o.me.name); }, [o?.me.name]);

  if (!signedIn) {
    return (
      <>
        <header className="page-head"><h1>Friends</h1></header>
        <Empty icon={UsersThree} title="Listen with friends">
          <p>See what your friends play and listen along in step, from your phone or this PC. It needs a Mero ID: log in with your phone's, or make a new one.</p>
          <Button kind="primary" onClick={() => go({ page: "settings", tab: "meroid" })}>Choose a Mero ID</Button>
        </Empty>
      </>
    );
  }
  if (!o) return <><header className="page-head"><h1>Friends</h1></header><p className="note">Loading…</p></>;

  const nowPlaying = o.friends.filter((f) => live(o, f));
  const others = o.friends.filter((f) => !live(o, f));
  return (
    <div className="friends">
      <header className="page-head">
        <h1>Friends</h1>
        <div className="page-actions">
          {link && <Button icon={Copy} onClick={() => void attempt(navigator.clipboard.writeText(link), "Your friend link is copied. Send it to a friend.")}>Copy my link</Button>}
          <Button icon={UserPlus} kind="primary" onClick={() => void addFriend()}>Add friend</Button>
        </div>
      </header>

      <ListeningBanner />

      {!o.me.username && (
        <div className="username-card">
          <span><b>Choose your username</b><i>Friends find you by it, and it's the name they see. You also get a password to log in on any device.</i></span>
          <Button kind="primary" onClick={() => setNaming(true)}>Choose username</Button>
        </div>
      )}
      {naming && <SetPin username={null} close={() => { setNaming(false); void load(); }} />}

      {o.listeners.length > 0 && (
        <div className="listen-banner hosting" role="status">
          <Headphones size={22} />
          <span><b>{o.listeners.map((l) => l.name).join(", ")}</b> {o.listeners.length === 1 ? "is" : "are"} listening along with you</span>
          {o.listeners.map((l) => <Button key={l.id} kind="quiet" onClick={() => void attempt(api.listenEnd(l.id))}>Stop {l.name}</Button>)}
        </div>
      )}

      {(o.incoming.length > 0 || o.listenAsks.length > 0) && (
        <section className="requests" aria-label="Waiting for you">
          {o.listenAsks.map((p) => (
            <div className="request" key={`l${p.id}`}>
              <Avatar person={p} /><span><b>{p.name}</b> wants to listen along with you</span>
              <Button kind="primary" onClick={() => void attempt(api.listenAllow(p.id), `${p.name} is listening along`)}>Let them</Button>
              <Button kind="quiet" onClick={() => void attempt(api.listenEnd(p.id))}>Not now</Button>
            </div>
          ))}
          {o.incoming.map((p) => (
            <div className="request" key={`f${p.id}`}>
              <Avatar person={p} /><span><b>{p.name}</b>{handle(p) && <i> {handle(p)}</i>} wants to be friends</span>
              <Button kind="primary" onClick={() => void attempt(api.friendAccept(p.id), `You and ${p.name} are friends`)}>Accept</Button>
              <Button kind="quiet" onClick={() => void attempt(api.friendRemove(p.id))}>Decline</Button>
            </div>
          ))}
        </section>
      )}

      {nowPlaying.length > 0 && (
        <>
          <Section title="Listening now" />
          <div className="live-grid">
            {nowPlaying.map((f) => {
              const p = f.presence!;
              const following = o.following?.id === f.id;
              return (
                <article className="live-card" key={f.id}>
                  <Cover url={p.thumb} size={96} />
                  <div>
                    <span className="who"><Avatar person={f} live />{f.name}</span>
                    <b>{p.title}</b>
                    <i>{p.artist}</i>
                    <div className="list-actions">
                      {following ? <Button onClick={() => void attempt(api.listenEnd(f.id))}>Stop listening</Button>
                        : <Button icon={Headphones} kind="primary" onClick={() => void listenAlong(f)}>Listen along</Button>}
                      <IconButton icon={Play} label={`Play ${p.title}`} onClick={() => void attempt(playSimilar(`${f.name}'s song`, { id: p.video, title: p.title, artist: p.artist, album: "", durationSec: Math.round(p.dur / 1000), thumbnailUrl: p.thumb }))} />
                    </div>
                  </div>
                </article>
              );
            })}
          </div>
        </>
      )}

      <Section title={o.friends.length ? `All friends (${o.friends.length})` : "All friends"} />
      {o.friends.length === 0
        ? <Empty icon={UsersThree} title="No friends yet"><p>Send your friend link, or add a friend by their Mero username.</p></Empty>
        : (
          <div className="people">
            {[...nowPlaying, ...others].map((f) => (
              <div className="person" key={f.id}>
                <Avatar person={f} live={live(o, f)} />
                <span><b>{f.name}</b><i>{!f.sharing ? "Keeps what they play private" : live(o, f) ? `Playing ${f.presence!.title}` : f.presence ? `Last played ${f.presence.title}` : handle(f) ?? "On Mero"}</i></span>
                <IconButton icon={X} label={`Remove ${f.name}`} size={16} onClick={() => { if (confirm(`Remove ${f.name} from your friends?`)) void attempt(api.friendRemove(f.id)); }} />
              </div>
            ))}
          </div>
        )}
      {o.outgoing.length > 0 && <p className="waiting">Waiting for {o.outgoing.map((p) => p.name).join(", ")} to accept.</p>}

      <Section title="You" />
      <div className="setting-row">
        <div><b>Your name for friends</b><i>{o.me.username ? `They can also find you as @${o.me.username}` : "Choose a username under Settings, Mero ID, so friends can find you"}</i></div>
        <div className="setting-control">
          <input className="field" value={name} maxLength={40} onChange={(e) => setName(e.currentTarget.value)} aria-label="Your name for friends" />
          <Button onClick={() => void attempt(api.friendProfile(name.trim(), undefined), "Saved")} disabled={!name.trim() || name.trim() === o.me.name}>Save</Button>
        </div>
      </div>
      <div className="setting-row">
        <div><b>Share what I play</b><i>Friends see your song and can listen along. Off keeps it private.</i></div>
        <label className="switch"><input type="checkbox" role="switch" checked={o.me.share} onChange={(e) => void attempt(api.friendProfile(undefined, e.currentTarget.checked))} /><span>{o.me.share ? "On" : "Off"}</span></label>
      </div>
    </div>
  );
}
