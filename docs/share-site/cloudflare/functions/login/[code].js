import { CODE, page } from "../_lib.js";

// GET /login/<code>  The page a phone's camera opens from the PC's QR when Mero doesn't take the link itself.
// The PC's key is after the "#", which browsers never send, so the site never sees it.
export function onRequestGet({ params }) {
  const code = CODE.test(params.code) ? params.code : null;
  return page({
    title: "Log in to Mero",
    description: "Approve this login in Mero on your phone.",
    image: "https://meroapp.pages.dev/logo.png",
    heading: "Approve this login on your phone",
    line: code
      ? `Open Mero on your phone, go to Settings → Mero ID → Approve a login, and enter ${code}.`
      : "Open Mero on your phone, go to Settings → Mero ID → Approve a login, and enter the code your computer shows.",
  });
}
