import { api, h, icon, store, toast, connected, ledPreview, viewHead, act } from "../core.js";

export async function render(el) {
  const head = viewHead("Home", "What your display is showing right now.");
  const nowCard = h("div", { class: "card" });
  const quick = h("div", { class: "card" });
  const recent = h("div", { class: "card" });
  const favs = h("div", { class: "card" });
  const starter = h("div", { class: "card", style: "margin-top:16px" });
  el.append(head, nowCard, starter, h("div", { class: "grid-2", style: "margin-top:16px" }, quick, favs), recent);

  const paint = (st) => {
    nowCard.replaceChildren(nowPlaying(st));
    quick.replaceChildren(...quickControls(st));
    recent.replaceChildren(...recentList(st));
    const on = connected();
    if (on !== starterOn) { starterOn = on; starter.replaceChildren(...quickStart()); }
  };
  let starterOn = null;
  paint(store.status);
  renderFavorites(favs);
  return store.on((s) => paint(s.status));
}

function nowPlaying(st) {
  if (!st || !st.connected) {
    return h("div", { class: "empty-state" },
      h("h2", {}, "No display connected"),
      h("p", {}, "Connect your LOY display, or try everything with the built-in simulator."),
      h("div", { class: "row", style: "justify-content:center" },
        h("a", { class: "btn primary", href: "#/displays" }, icon("i-bt"), "Connect a display"),
        h("button", { class: "btn", onclick: (e) => act(e.currentTarget, () => api("/api/connect", { body: { mock: true } }), "Simulator connected") }, "Start simulator")));
  }
  const np = st.now_playing || {};
  return h("div", { class: "now" },
    ledPreview(np.preview_url, { alt: np.title || "Display preview" }),
    h("div", { class: "stack" },
      h("div", { class: "muted small" }, "Now showing"),
      h("h2", {}, np.title || "Nothing sent yet"),
      np.subtitle ? h("div", { class: "muted" }, np.subtitle) : null,
      h("dl", { class: "kv" },
        h("dt", {}, "Display"), h("dd", {}, st.mode === "mock" ? "Simulator" : (st.device_name || "LOY display")),
        h("dt", {}, "Power"), h("dd", {}, st.power_on === false ? "Off" : "On"),
        h("dt", {}, "Brightness"), h("dd", {}, String(st.brightness ?? "?")),
        st.schedule_summary && st.schedule_summary.enabled
          ? [h("dt", {}, "Schedule"), h("dd", {}, (st.schedule_summary.active && st.schedule_summary.active.name) || "On, nothing active now")] : null),
      st.mode === "mock" ? h("div", {}, h("span", { class: "badge sim" }, "Simulated: nothing is sent over Bluetooth")) : null));
}

// One-tap content for the first minutes: the shortest path from "connected" to "something on my display".
const STARTERS = [
  ["42_synthwave_highway.gif", "Synthwave"], ["46_northern_lights.gif", "Northern Lights"], ["29_aquarium.gif", "Aquarium"],
  ["31_sleeping_cat.gif", "Sleeping Cat"], ["02_pulsing_heart.gif", "Heart"], ["57_koi_pond.gif", "Koi Pond"], ["55_midnight_city.gif", "Midnight City"], ["43_midnight_campfire.gif", "Campfire"],
];

function quickStart() {
  const on = connected();
  const send = (fn, label) => async (e) => {
    if (!connected()) { toast("Connect a display first", "error"); return; }
    await act(e.currentTarget, fn, `Sent ${label}`);
  };
  const tiles = h("div", { class: "tiles quick-tiles" },
    h("button", { class: "tile", "aria-disabled": String(!on), onclick: send(() => api("/api/hw_text_clock", { body: { shape: "hw_neon_ring", color: "#05d9e8", accent: "#ff2a6d" } }), "Neon clock") },
      ledPreview("/api/hw_clock_preview/hw_neon_ring?color=%2305d9e8&accent=%23ff2a6d", { alt: "Neon clock" }), h("span", { class: "t-name" }, "Clock"), h("span", { class: "t-sub" }, "Keeps time on its own")),
    ...STARTERS.map(([file, label]) => h("button", { class: "tile", "aria-disabled": String(!on), onclick: send(() => api("/api/gif_pack/send", { body: { file } }), label) },
      ledPreview(`/gifs/${encodeURIComponent(file)}`, { alt: label }), h("span", { class: "t-name" }, label))));
  return [
    h("div", { class: "card-head" }, h("h2", {}, "Quick start"),
      h("div", { class: "row" }, h("a", { class: "btn sm", href: "#/library" }, "All animations"), h("a", { class: "btn sm", href: "#/clocks" }, "All clocks"))),
    h("p", { class: "muted small" }, on ? "Tap one to show it on your display." : "Connect a display (or the simulator) first, then tap one to show it."),
    tiles,
  ];
}

function quickControls(st) {
  const on = connected();
  const bri = h("input", { type: "range", min: 0, max: 15, value: st?.brightness ?? 8, disabled: !on, "aria-label": "Brightness" });
  let t;
  bri.oninput = () => { clearTimeout(t); t = setTimeout(() => api("/api/control", { body: { action: "brightness", level: Number(bri.value) } }), 250); };
  return [
    h("div", { class: "card-head" }, h("h2", {}, "Quick controls")),
    h("label", { class: "field" }, "Brightness", bri),
    h("div", { class: "row", style: "margin-top:12px" },
      h("button", { class: "btn", disabled: !on, onclick: (e) => act(e.currentTarget, () => api("/api/control", { body: { action: "power", on: st?.power_on === false } })) }, icon("i-power"), st?.power_on === false ? "Turn on" : "Turn off"),
      h("button", { class: "btn", disabled: !on, onclick: (e) => act(e.currentTarget, () => api("/api/control", { body: { action: "sync_time" } }), "Clock synced") }, icon("i-clock"), "Sync time"),
      h("button", { class: "btn", disabled: !on, onclick: (e) => act(e.currentTarget, () => api("/api/playlist/next", { body: {} }), "Next playlist item") }, icon("i-next"), "Playlist next")),
  ];
}

function recentList(st) {
  const items = (st && st.recent_sent) || [];
  return [
    h("div", { class: "card-head" }, h("h2", {}, "Recently sent")),
    items.length
      ? h("div", { class: "list" }, items.slice(0, 6).map((r) => h("div", { class: "list-item" },
          h("div", { class: "grow" }, h("div", { class: "title" }, r.label || r.title || "Item"), h("div", { class: "sub" }, [r.source, r.time].filter(Boolean).join(" · "))))))
      : h("p", { class: "muted" }, "Nothing yet. Send something from the Library or Studio."),
  ];
}

async function renderFavorites(box) {
  box.replaceChildren(h("div", { class: "card-head" }, h("h2", {}, "Favorites"), h("a", { class: "btn sm", href: "#/library" }, "Library")));
  const favs = (store.settings && store.settings.favorites) || [];
  if (!favs.length) { box.append(h("p", { class: "muted" }, "Star a GIF in the Library to pin it here.")); return; }
  const tiles = h("div", { class: "tiles" });
  for (const f of favs.slice(0, 8)) {
    tiles.append(h("button", { class: "tile", onclick: async () => {
      if (!connected()) { toast("Connect a display first", "error"); return; }
      await api("/api/gif_pack/send", { body: { file: f.target } });
      toast(`Sent ${f.label}`, "ok");
    } }, ledPreview(`/gifs/${encodeURIComponent(f.target)}`, { alt: f.label }), h("span", { class: "t-name" }, f.label)));
  }
  box.append(tiles);
}
