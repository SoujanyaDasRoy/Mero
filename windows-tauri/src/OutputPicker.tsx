// Which speakers Mero plays through: whatever Windows uses, or one chosen by name.

import { Check, SpeakerHifi } from "@phosphor-icons/react";
import { DropdownMenu } from "radix-ui";
import { useState } from "react";
import { api } from "./api";
import { attempt } from "./parts";
import { useSettings } from "./state";

export function OutputMenu({ children }: { children: React.ReactNode }) {
  const chosen = useSettings().output_device || null;
  const [devices, setDevices] = useState<string[]>([]);
  const pick = (name: string | null) => void attempt(api.setOutputDevice(name), `Playing on ${name ?? "the Windows default"}`);
  const item = (name: string | null, label: string) => (
    <DropdownMenu.Item key={label} className="menu-item" onSelect={() => pick(name)}>
      {label}{chosen === name && <Check size={16} weight="bold" className="end tick" />}
    </DropdownMenu.Item>
  );
  return (
    <DropdownMenu.Root onOpenChange={(open) => open && void api.outputDevices().then(setDevices)}>
      <DropdownMenu.Trigger asChild>{children}</DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content className="menu" side="top" align="end" sideOffset={8} collisionPadding={8}>
          <DropdownMenu.Label className="menu-title">Play on</DropdownMenu.Label>
          {item(null, "Windows default")}
          {devices.map((d) => item(d, d))}
          {chosen && !devices.includes(chosen) && item(chosen, `${chosen} (not connected)`)}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}

export function OutputButton() {
  return (
    <OutputMenu>
      <button className="icon-button output-button" aria-label="Play on" title="Play on">
        <SpeakerHifi size={20} />
      </button>
    </OutputMenu>
  );
}
