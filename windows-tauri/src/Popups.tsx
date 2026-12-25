// Floating cards for what friends ask of you right now: to listen along, to be friends; and a word in passing when a friend
// starts playing, or when listening along starts or ends. They float above whatever page is open, so nobody has to be on the Friends page to see them.
import { Headphones, UserPlus, X } from "@phosphor-icons/react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { useEffect, useRef, useState } from "react";
import { api } from "./api";
import { type Person, listenAlong, started, useFriends } from "./Friends";
import { Cover, attempt } from "./parts";
import { go } from "./state";

interface Card {
  key: string;
  icon: "listen" | "friend";
  title: string;
  body: string;
  /** The song's cover, in place of the icon. */
  cover?: string | null;
  /** The main button and what it does; none for a passing word. */
  yes?: [string, () => Promise<unknown>];
  no?: [string, () => Promise<unknown>];
  /** Gone by itself after this many ms. */
  passing?: number;
}

const initial = (p: Person) => (p.name || p.username || "?").trim()[0]?.toUpperCase() ?? "?";

export function Popups() {
  const o = useFriends((s) => s.overview);
  const [dismissed, setDismissed] = useState<Set<string>>(new Set());
  const [words, setWords] = useState<Card[]>([]);
  const was = useRef<{ following: string | null; name: string }>({ following: null, name: "" });
  const still = useReducedMotion();

  // listening along starting or ending is said once, in passing
  useEffect(() => {
    const now = o?.following?.state === "on" ? String(o.following.id) : null;
    const before = was.current.following;
    if (now && now !== before) {
      say({ key: `on-${now}-${Date.now()}`, icon: "listen", title: `Listening along with ${o!.following!.name}`, body: "You'll hear what they play, from where they are.", passing: 5000 });
    } else if (!now && before) {
      say({ key: `off-${before}-${Date.now()}`, icon: "listen", title: "Listening along ended", body: `You're back to your own music.`, passing: 4000 });
    }
    was.current = { following: now, name: o?.following?.name ?? "" };
  }, [o?.following?.id, o?.following?.state]);

  // a friend who has just started playing: their song, and one button to hear it with them
  useEffect(() => {
    if (!o) return;
    for (const f of started(o).slice(0, 2)) {
      say({ key: `live-${f.id}-${o.now}`, icon: "listen", title: `${f.name} is playing`, body: `${f.presence!.title} · ${f.presence!.artist}`, cover: f.presence!.thumb, yes: ["Listen along", () => listenAlong(f)], passing: 8000 });
    }
  }, [o]);

  function say(card: Card) {
    setWords((w) => [...w, card]);
    setTimeout(() => setWords((w) => w.filter((c) => c.key !== card.key)), card.passing);
  }

  const dismiss = (key: string) => { setDismissed((d) => new Set(d).add(key)); setWords((w) => w.filter((c) => c.key !== key)); };
  const asks: Card[] = (o?.listenAsks ?? []).map((p) => ({
    key: `ask-${p.id}`,
    icon: "listen",
    title: `${p.name} wants to listen along`,
    body: "They'll hear what you play, from right where you are.",
    yes: ["Let them", () => api.listenAllow(p.id)],
    no: ["Not now", () => api.listenEnd(p.id)],
  }));
  const requests: Card[] = (o?.incoming ?? []).map((p) => ({
    key: `friend-${p.id}`,
    icon: "friend",
    title: `${p.name} wants to be friends`,
    body: p.username ? `@${p.username} on Mero` : "On Mero",
    yes: ["Accept", () => api.friendAccept(p.id)],
    no: ["Decline", () => api.friendRemove(p.id)],
  }));
  const cards = [...asks, ...requests].filter((c) => !dismissed.has(c.key)).concat(words).slice(0, 3);
  const people = new Map([...(o?.listenAsks ?? []), ...(o?.incoming ?? [])].map((p) => [p.id, p]));

  return (
    <div className="popups" aria-live="polite">
      <AnimatePresence initial={false}>
        {cards.map((c) => {
          const id = Number(c.key.split("-")[1]);
          const who = people.get(id);
          return (
            <motion.div
              key={c.key}
              className="popup"
              role="status"
              layout={!still}
              initial={still ? false : { opacity: 0, y: 24, scale: 0.96 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={still ? { opacity: 0 } : { opacity: 0, x: 40, transition: { duration: 0.18 } }}
              transition={{ type: "spring", stiffness: 380, damping: 30 }}
            >
              {c.cover !== undefined ? <Cover url={c.cover} size={48} /> : <span className="popup-icon">{who ? initial(who) : c.icon === "listen" ? <Headphones size={20} weight="fill" /> : <UserPlus size={20} />}</span>}
              <div className="popup-words">
                <b>{c.title}</b>
                <i>{c.body}</i>
                {(c.yes || c.no) && (
                  <div className="popup-actions">
                    {c.yes && <button className="button primary" onClick={() => { dismiss(c.key); void attempt(c.yes![1]()); }}>{c.yes[0]}</button>}
                    {c.no && <button className="button quiet" onClick={() => { dismiss(c.key); void attempt(c.no![1]()); }}>{c.no[0]}</button>}
                    <button className="button quiet" onClick={() => { if (c.passing) dismiss(c.key); go({ page: "friends" }); }}>Friends</button>
                  </div>
                )}
              </div>
              <button className="icon-button popup-close" aria-label="Close" onClick={() => dismiss(c.key)}><X size={16} /></button>
            </motion.div>
          );
        })}
      </AnimatePresence>
    </div>
  );
}
