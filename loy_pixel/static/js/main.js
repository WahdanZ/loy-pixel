// LOY Pixel app shell: navigation, live status over WebSocket, theme, onboarding and login.
import { api, h, icon, store, toast, connected } from "./core.js";
import * as home from "./views/home.js";
import * as displays from "./views/displays.js";
import * as library from "./views/library.js";
import * as studio from "./views/studio.js";
import * as clocks from "./views/clocks.js";
import * as schedule from "./views/schedule.js";
import * as settings from "./views/settings.js";
import * as developer from "./views/developer.js";
import * as onboarding from "./views/onboarding.js";

const ROUTES = [
  { id: "home", label: "Home", icon: "i-home", view: home, mobile: true },
  { id: "displays", label: "Displays", icon: "i-display", view: displays },
  { id: "library", label: "Library", icon: "i-library", view: library, mobile: true },
  { id: "studio", label: "Studio", icon: "i-studio", view: studio, mobile: true },
  { id: "clocks", label: "Clocks", icon: "i-clock", view: clocks, mobile: true },
  { id: "schedule", label: "Schedule", icon: "i-calendar", view: schedule },
  { id: "settings", label: "Settings", icon: "i-settings", view: settings, mobile: true, sep: true },
  { id: "developer", label: "Developer", icon: "i-dev", view: developer },
];

const viewEl = document.getElementById("view");
let current = null;
let cleanup = null;

function routeFromHash() {
  const id = (location.hash.replace(/^#\/?/, "").split("/")[0]) || "home";
  return ROUTES.find((r) => r.id === id) || ROUTES[0];
}

function renderNav(active) {
  const item = (r) => h("a", { class: "nav-item", href: `#/${r.id}`, "aria-current": r.id === active ? "page" : null },
    icon(r.icon), h("span", {}, r.label));
  const side = document.getElementById("navMain");
  side.replaceChildren(...ROUTES.flatMap((r) => (r.sep ? [h("div", { class: "nav-sep" }), item(r)] : [item(r)])));
  document.getElementById("tabbar").replaceChildren(...ROUTES.filter((r) => r.mobile).map(item));
}

async function render() {
  const route = routeFromHash();
  if (cleanup) { try { cleanup(); } catch (_) { /* ignore */ } cleanup = null; }
  current = route;
  renderNav(route.id);
  viewEl.replaceChildren();
  document.title = `${route.label} · LOY Pixel`;
  try {
    cleanup = (await route.view.render(viewEl)) || null;
  } catch (e) {
    console.error(e);
    viewEl.append(h("div", { class: "callout warn" }, `This page failed to load: ${e.message}`));
  }
  window.scrollTo(0, 0);
  viewEl.focus({ preventScroll: true });
}

function updatePill(st) {
  const pill = document.getElementById("connPill");
  const dot = pill.querySelector(".dot");
  const label = pill.querySelector("span:last-child");
  if (st && st.connected) {
    dot.className = "dot ok";
    const sim = st.mode === "mock";
    label.textContent = `${sim ? "Simulator" : (st.device_name || "Display")} · ${st.power_on === false ? "off" : `brightness ${st.brightness ?? "?"}`}`;
  } else {
    dot.className = "dot";
    label.textContent = "Not connected";
  }
  const ver = document.getElementById("sideVer");
  if (ver) ver.textContent = st ? `v${st.app_version}` : "";
}

function updateTransfer(tr) {
  const box = document.getElementById("transfer");
  if (!tr || !tr.active) { box.classList.add("hidden"); return; }
  box.classList.remove("hidden");
  document.getElementById("transferLabel").textContent = tr.label || "Sending to display";
  const pct = Math.round(tr.percent || 0);
  document.getElementById("transferPct").textContent = `${pct}%${tr.eta_s ? ` · ${Math.ceil(tr.eta_s)}s left` : ""}`;
  document.getElementById("transferBar").style.width = `${pct}%`;
}

let wsDelay = 1500;
let wsWasOpen = false;

function serverUnreachable() {
  // The app server (desktop app / `loy-pixel`) stopped, or the phone left the Wi-Fi.
  const pill = document.getElementById("connPill");
  pill.querySelector(".dot").className = "dot bad";
  pill.querySelector("span:last-child").textContent = "Can't reach LOY Pixel, retrying…";
}

function connectWs() {
  const proto = location.protocol === "https:" ? "wss" : "ws";
  const ws = new WebSocket(`${proto}://${location.host}/ws`);
  let ping;
  ws.onopen = () => {
    wsDelay = 1500;
    if (wsWasOpen) api("/api/status", { quiet: true }).then((st) => { store.set({ status: st }); updatePill(st); }).catch(() => {});
    wsWasOpen = true;
    ping = setInterval(() => ws.readyState === 1 && ws.send("ping"), 20000);
  };
  ws.onmessage = (ev) => {
    let msg;
    try { msg = JSON.parse(ev.data); } catch (_) { return; }
    if (msg.event === "status_update") { store.set({ status: msg.data }); updatePill(msg.data); }
    else if (msg.event === "transfer_update") updateTransfer(msg.data);
    else if (msg.event === "settings_update") { store.set({ settings: msg.data }); applyTheme(msg.data.theme); }
    else window.dispatchEvent(new CustomEvent(`loy:${msg.event}`, { detail: msg.data }));
  };
  ws.onclose = () => {
    clearInterval(ping);
    if (wsWasOpen) serverUnreachable();
    setTimeout(connectWs, wsDelay);
    wsDelay = Math.min(wsDelay * 2, 15000);
  };
}

function applyTheme(theme) {
  const t = theme === "system"
    ? (matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark")
    : (theme || "dark");
  document.documentElement.dataset.theme = t;
  document.querySelector('meta[name="theme-color"]').content = t === "light" ? "#f4f5f8" : "#0a0c10";
}

async function refreshStatus() {
  try {
    const st = await api("/api/status", { quiet: true });
    store.set({ status: st });
    updatePill(st);
  } catch (_) { /* ws will retry */ }
}

function renderLogin(info) {
  document.querySelector(".shell").classList.add("hidden");
  document.getElementById("tabbar").classList.add("hidden");
  const pwd = h("input", { type: "password", id: "loginPwd", autocomplete: "current-password", required: true });
  const form = h("form", { class: "card onboard", style: "max-width:420px" },
    h("img", { class: "hero", src: "/static/icon-512.png", alt: "" }),
    h("h1", {}, "LOY Pixel"),
    info.setup_required
      ? h("p", { class: "muted" }, "Remote access is not set up yet. Set a password on the computer running LOY Pixel (Settings → Remote access), then come back.")
      : h("div", { class: "stack", style: "text-align:left" },
          h("label", { class: "field", for: "loginPwd" }, "Password", pwd),
          h("button", { class: "btn primary", type: "submit" }, "Unlock")));
  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    try {
      await api("/api/auth/login", { body: { password: pwd.value, device: navigator.userAgent.slice(0, 60) } });
      location.reload();
    } catch (_) { pwd.select(); }
  });
  document.body.append(form);
}

async function boot() {
  let auth = null;
  try { auth = await api("/api/auth/status", { quiet: true }); } catch (_) { /* offline */ }
  if (auth && !auth.is_local && !auth.authenticated) { renderLogin(auth); return; }
  window.addEventListener("loy:auth-required", () => location.reload());

  try {
    const s = await api("/api/settings", { quiet: true });
    store.set({ settings: s.settings, version: s.version });
    applyTheme(s.settings.theme);
  } catch (_) { applyTheme("dark"); }
  matchMedia("(prefers-color-scheme: light)").addEventListener("change", () => applyTheme(store.settings?.theme));

  document.getElementById("topTheme").onclick = async () => {
    const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
    applyTheme(next);
    try { const r = await api("/api/settings", { body: { theme: next }, quiet: true }); store.set({ settings: r.settings }); } catch (_) { /* local only */ }
  };
  document.getElementById("topPower").onclick = async () => {
    if (!connected()) { toast("Connect a display first", "error"); return; }
    const on = store.status.power_on === false;
    await api("/api/control", { body: { action: "power", on } });
    toast(on ? "Display on" : "Display off", "ok");
  };
  document.getElementById("transferCancel").onclick = () => api("/api/transfer/cancel", { body: {} });

  await refreshStatus();
  connectWs();
  if (auth && auth.is_local && store.settings && store.settings.update_check) {
    api("/api/update/check", { quiet: true }).then((r) => {
      if (!r.update_available) return;
      document.getElementById("sideFoot").append(" · ", h("a", { href: r.release_url, target: "_blank", rel: "noopener" }, `${r.latest} available`));
    }).catch(() => {});
  }

  if (store.settings && !store.settings.onboarding_done && !location.hash) {
    renderNav("");
    await onboarding.render(viewEl, () => { location.hash = "#/home"; });
  } else {
    await render();
  }
  window.addEventListener("hashchange", render);

  if ("serviceWorker" in navigator && location.hostname !== "127.0.0.1" && location.hostname !== "localhost") {
    navigator.serviceWorker.register("/sw.js").catch(() => {});
  }
}

boot();
