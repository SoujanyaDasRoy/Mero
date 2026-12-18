// The sleep timer's button, in the player bar and in Now Playing. The phone's choices (SleepTimerSheet.kt).

import { Check, Moon } from "@phosphor-icons/react";
import { DropdownMenu } from "radix-ui";
import { useState } from "react";
import { api } from "./api";
import { attempt } from "./parts";
import { usePlayer } from "./state";

const PRESETS = [15, 30, 45, 60, 90];

export function SleepButton() {
  const until = usePlayer((p) => p.sleepUntilMs);
  const afterTrack = usePlayer((p) => p.sleepAfterTrack);
  const [now, setNow] = useState(Date.now);
  const left = until ? Math.max(1, Math.ceil((until - now) / 60_000)) : null;
  const on = left !== null || afterTrack;
  const says = left !== null ? `Sleep timer: ${left} min left` : afterTrack ? "Sleep timer: stops after this song" : "Sleep timer";
  const set = (minutes: number | null, after: boolean, done: string) => void attempt(api.setSleep(minutes, after), done);
  return (
    <DropdownMenu.Root onOpenChange={() => setNow(Date.now())}>
      <DropdownMenu.Trigger asChild>
        <button className="icon-button sleep" data-on={on || undefined} aria-label={says} title={says} onPointerEnter={() => setNow(Date.now())}>
          <Moon size={20} weight={on ? "fill" : "regular"} />
        </button>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content className="menu" side="top" align="end" sideOffset={8} collisionPadding={8}>
          <DropdownMenu.Label className="menu-title">{says}</DropdownMenu.Label>
          {PRESETS.map((m) => <DropdownMenu.Item key={m} className="menu-item" onSelect={() => set(m, false, `Pausing in ${m} minutes`)}>{m} minutes</DropdownMenu.Item>)}
          <DropdownMenu.Item className="menu-item" onSelect={() => set(null, true, "Stopping at the end of this song")}>
            At the end of this song{afterTrack && <Check size={16} weight="bold" className="end tick" />}
          </DropdownMenu.Item>
          {on && <>
            <DropdownMenu.Separator className="menu-line" />
            <DropdownMenu.Item className="menu-item" onSelect={() => set(null, false, "Sleep timer off")}>Turn off</DropdownMenu.Item>
          </>}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
