import { CODE, page } from "../_lib.js";

// /f/<code>: a friend link. Mero opens it and asks before sending the friend request; anyone else sees this page.
export async function onRequestGet({ params, request }) {
  const origin = new URL(request.url).origin;
  const ok = CODE.test(params.code);
  return page({
    title: ok ? "Add me on Mero" : "Mero",
    description: ok ? "Be friends on Mero: see what each other is playing and listen along." : "",
    image: origin + "/logo.png",
    heading: ok ? "Add me on Mero" : "This friend link isn't right",
    line: ok ? "Open this link with Mero (1.16 or newer) to send a friend request." : "Check the link with whoever sent it.",
    action: ok ? { href: `mero://f/${params.code}`, label: "On a PC? Open in Mero for Windows" } : null,
  });
}
