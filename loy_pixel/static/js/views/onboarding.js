import { api, h, store } from "../core.js";

export async function render(el, done) {
  const finish = async (target) => {
    try { const r = await api("/api/settings", { body: { onboarding_done: true }, quiet: true }); store.set({ settings: r.settings }); } catch (_) { /* ignore */ }
    location.hash = target;
    if (done && target === "#/home") done();
  };
  el.append(h("section", { class: "onboard" },
    h("img", { class: "hero", src: "/static/icon-512.png", alt: "LOY Pixel logo" }),
    h("h1", {}, "Welcome to LOY Pixel"),
    h("p", { class: "muted" }, "Your pixels. Your rules. Control your 64×64 LOY LED display over Bluetooth: no account, no cloud, no tracking."),
    h("div", { class: "card steps" },
      step(1, "Plug in your display", "Power it over USB and close the phone app if it is connected. A display can only talk to one app at a time."),
      step(2, "Connect", "Open Displays and scan. LOY Pixel remembers the display and reconnects automatically."),
      step(3, "Make it yours", "Send a GIF from the Library, draw in the Studio, pick a clock, or set a weekly schedule."),
    ),
    h("div", { class: "row", style: "justify-content:center" },
      h("button", { class: "btn primary", onclick: () => finish("#/displays") }, "Connect a display"),
      h("button", { class: "btn", onclick: async () => {
        await api("/api/connect", { body: { mock: true } }).catch(() => null);
        finish("#/home");
      } }, "Try the simulator")),
    h("p", { class: "muted small", style: "margin-top:18px" },
      "LOY Pixel is an independent open-source project and is not affiliated with the display's manufacturer.")));
}

function step(n, title, text) {
  return h("div", { class: "step" }, h("b", { class: "n" }, String(n)), h("div", {}, h("b", {}, title), h("div", { class: "muted small" }, text)));
}
