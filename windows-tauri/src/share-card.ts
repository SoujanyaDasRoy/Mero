// A song or playlist as a picture for a chat: the phone's share card (ui/components/ShareCards.kt), same sizes, and its
// captions (data/Captions.kt, WhatsApp's *bold*).

import { type Song, songLink } from "./api";
import { art } from "./state";
import logo from "./assets/mero_tile.png";

const SIZE = 1080;

const block = (name: string, sub: string, action: string, link: string) =>
  `${name.replaceAll("*", "").trim() ? `*${name.replaceAll("*", "").trim()}*` : "Mero"}${sub ? `\n${sub}` : ""}\n\n${action}\n${link}`;

/** null when the picture cannot be had: the card draws a note in its place. */
const picture = (url: string | null | undefined) =>
  new Promise<HTMLImageElement | null>((done) => {
    if (!url) return done(null);
    const img = new Image();
    // without this the canvas may not be read back; the image hosts allow it
    if (url.startsWith("http")) img.crossOrigin = "anonymous";
    img.onload = () => done(img);
    img.onerror = () => done(null);
    img.src = url;
  });

const coverOf = async (song: Song) =>
  (await picture(art(song.thumbnailUrl, 800))) ?? picture(`https://i.ytimg.com/vi/${song.id}/hqdefault.jpg`);

/** A square cut from the middle of the picture into a rounded square. */
function cover(c: CanvasRenderingContext2D, img: HTMLImageElement | null, x: number, y: number, side: number, radius: number) {
  c.save();
  c.beginPath();
  c.roundRect(x, y, side, side, radius);
  c.clip();
  if (img) {
    const s = Math.min(img.naturalWidth, img.naturalHeight);
    c.drawImage(img, (img.naturalWidth - s) / 2, (img.naturalHeight - s) / 2, s, s, x, y, side, side);
  } else {
    c.fillStyle = "#2b2930";
    c.fillRect(x, y, side, side);
    c.fillStyle = "rgb(255 255 255 / 40%)";
    c.textAlign = "center";
    c.font = `${side / 2}px sans-serif`;
    c.fillText("♪", x + side / 2, y + side * 0.67);
  }
  c.restore();
}

function shadow(c: CanvasRenderingContext2D, x: number, y: number, side: number, radius: number) {
  c.save();
  c.shadowColor = "rgb(0 0 0 / 50%)";
  c.shadowBlur = 96;
  c.shadowOffsetY = 20;
  c.fillStyle = "#000";
  c.beginPath();
  c.roundRect(x, y, side, side, radius);
  c.fill();
  c.restore();
}

/** Centred words, at most `lines` of them, the last one cut with an ellipsis. Returns the height used. */
function words(c: CanvasRenderingContext2D, text: string, top: number, px: number, weight: number, colour: string, lines: number): number {
  c.font = `${weight} ${px}px ${getComputedStyle(document.body).fontFamily}`;
  c.fillStyle = colour;
  c.textAlign = "center";
  const rows: string[] = [""];
  for (const word of text.split(/\s+/)) {
    const next = rows[rows.length - 1] ? `${rows[rows.length - 1]} ${word}` : word;
    if (c.measureText(next).width <= 900 || !rows[rows.length - 1]) rows[rows.length - 1] = next;
    else rows.push(word);
  }
  const shown = rows.slice(0, lines);
  if (rows.length > lines) shown[lines - 1] += "…";
  shown.forEach((row, i) => {
    let fit = row;
    while (c.measureText(fit).width > 900 && fit.length > 2) fit = `${fit.slice(0, -2).trimEnd()}…`;
    c.fillText(fit, SIZE / 2, top + px + i * px * 1.3);
  });
  return shown.length * px * 1.3;
}

async function card(covers: (HTMLImageElement | null)[], title: string, sub: string): Promise<Blob> {
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = SIZE;
  const c = canvas.getContext("2d")!;
  c.fillStyle = "#1d1b20";
  c.fillRect(0, 0, SIZE, SIZE);
  if (covers[0]) {
    // the cover as a soft wash, drawn past the edges so the blur has something to take from
    c.filter = "blur(90px)";
    c.drawImage(covers[0], -200, -200, SIZE + 400, SIZE + 400);
    c.filter = "none";
  }
  const shade = c.createLinearGradient(0, 0, 0, SIZE);
  shade.addColorStop(0, "rgb(0 0 0 / 40%)");
  shade.addColorStop(1, "rgb(0 0 0 / 85%)");
  c.fillStyle = shade;
  c.fillRect(0, 0, SIZE, SIZE);

  if (covers.length === 4) {
    const side = 270, gap = 20, left = (SIZE - (side * 2 + gap)) / 2;
    shadow(c, left, 96, side * 2 + gap, 44);
    covers.forEach((img, i) => cover(c, img, left + (i % 2) * (side + gap), 96 + Math.floor(i / 2) * (side + gap), side, 28));
  } else {
    shadow(c, 260, 96, 560, 44);
    cover(c, covers[0] ?? null, 260, 96, 560, 44);
  }
  const used = words(c, title, 712, 64, 800, "#fff", 2);
  words(c, sub, 712 + used + 6, 40, 500, "rgb(255 255 255 / 78%)", 1);

  const mark = await picture(logo);
  c.font = `700 34px ${getComputedStyle(document.body).fontFamily}`;
  const x = (SIZE - (52 + 16 + c.measureText("Mero").width)) / 2;
  cover(c, mark, x, 990, 52, 14);
  c.fillStyle = "rgb(255 255 255 / 70%)";
  c.textAlign = "left";
  c.fillText("Mero", x + 68, 1028);

  return new Promise((done, failed) => canvas.toBlob((b) => (b ? done(b) : failed(new Error("Couldn't draw the picture."))), "image/png"));
}

/** The picture and its caption on the clipboard: a chat takes whichever it can, or both. */
const put = (png: Promise<Blob>, caption: string) =>
  navigator.clipboard.write([new ClipboardItem({ "image/png": png, "text/plain": new Blob([caption], { type: "text/plain" }) })]);

export const copySongCard = (song: Song) =>
  put(coverOf(song).then((img) => card([img], song.title, song.artist)), block(song.title, song.artist.trim(), "Listen on Mero", songLink(song.id)));

/** `link` is made first, as the caption carries it. `own` is the playlist's chosen cover. */
export function copyPlaylistCard(name: string, songs: Song[], own: string | null | undefined, link: string) {
  const covers = async () => {
    const chosen = own ? await picture(own) : null;
    if (chosen) return [chosen];
    const distinct = [...new Map(songs.map((s) => [s.thumbnailUrl ?? s.id, s])).values()].slice(0, 10);
    const found = (await Promise.all(distinct.map(coverOf))).filter((i) => i !== null);
    return found.length >= 4 ? found.slice(0, 4) : found.slice(0, 1);
  };
  const n = songs.length === 1 ? "1 song" : `${songs.length} songs`;
  return put(covers().then((c) => card(c, name, n)), block(name, `Playlist · ${n}`, "Open in Mero", link));
}
