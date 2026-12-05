import { api, h, icon, store, toast, connected, viewHead, act, confirmDialog } from "../core.js";

export async function render(el) {
  const head = viewHead("Displays", "Find, connect and adjust your LOY LED display.");
  const current = h("div", { class: "card" });
  const scan = h("div", { class: "card" });
  const adjust = h("div", { class: "card" });
  const details = h("div", { class: "card" });
  el.append(head, current, h("div", { class: "grid-2", style: "margin-top:16px" }, adjust, details), scan);

  const paint = (st) => {
    current.replaceChildren(...currentDisplay(st).filter(Boolean));
    adjust.replaceChildren(...adjustCard(st).filter(Boolean));
    details.replaceChildren(...detailsCard(st).filter(Boolean));
  };
  paint(store.status);
  scan.replaceChildren(...scanCard());
  return store.on((s) => paint(s.status));
}

function currentDisplay(st) {
  if (!st || !st.connected) {
    return [h("div", { class: "card-head" }, h("h2", {}, "No display connected")),
      h("p", { class: "muted" }, "Scan below. If your display does not appear: make sure it has USB power and that the LOY phone app is closed (the display accepts one connection at a time).")];
  }
  const sim = st.mode === "mock";
  return [
    h("div", { class: "card-head" },
      h("div", {}, h("h2", {}, sim ? "Simulator" : (st.device_name || "LOY display")),
        h("div", { class: "muted small mono" }, sim ? "No Bluetooth traffic" : (st.address || ""))),
      h("div", { class: "row" },
        sim ? h("span", { class: "badge sim" }, "Simulated") : h("span", { class: "badge verified" }, "Connected"),
        h("button", { class: "btn", onclick: (e) => act(e.currentTarget, () => api("/api/disconnect", { body: {} }), "Disconnected") }, "Disconnect"))),
  ];
}

function adjustCard(st) {
  const on = connected();
  const bri = h("input", { type: "range", min: 0, max: 15, value: st?.brightness ?? 8, disabled: !on, "aria-label": "Brightness" });
  let t;
  bri.oninput = () => { clearTimeout(t); t = setTimeout(() => api("/api/control", { body: { action: "brightness", level: Number(bri.value) } }), 250); };
  const ctl = (body, msg) => (e) => act(e.currentTarget, () => api("/api/control", { body }), msg);
  return [
    h("div", { class: "card-head" }, h("h2", {}, "Adjust")),
    h("label", { class: "field" }, `Brightness (0–15)`, bri),
    h("div", { class: "row", style: "margin-top:12px" },
      h("button", { class: "btn", disabled: !on, onclick: ctl({ action: "power", on: true }, "Display on") }, icon("i-power"), "On"),
      h("button", { class: "btn", disabled: !on, onclick: ctl({ action: "power", on: false }, "Display off") }, "Off"),
      h("button", { class: "btn", disabled: !on, onclick: ctl({ action: "sync_time" }, "Time synced") }, icon("i-clock"), "Sync time")),
    h("div", { class: "row", style: "margin-top:12px" },
      h("span", { class: "muted small" }, "Rotate"),
      ...[0, 90, 180, 270].map((d) => h("button", { class: "btn sm", disabled: !on, "aria-pressed": String(st?.rotation === d), onclick: ctl({ action: "rotate", degrees: d }, `Rotated ${d}°`) }, `${d}°`)),
      h("label", { class: "row small" }, h("input", { type: "checkbox", checked: !!st?.mirror, disabled: !on, onchange: (e) => api("/api/control", { body: { action: "mirror", enabled: e.target.checked } }) }), "Mirror")),
    h("div", { class: "row", style: "margin-top:16px" },
      h("button", { class: "btn danger", disabled: !on || st?.mode === "mock", onclick: repair }, "Repair display…")),
  ];
}

async function repair(e) {
  const ok = await confirmDialog({
    title: "Repair display?",
    body: "This formats the display's program memory (its own Format Flash command), then puts back what is showing now. Use it when switching gets stuck or shows the factory screen. Everything stored on the display is erased.",
    ok: "Repair", danger: true,
  });
  if (ok) await act(e.target, () => api("/api/display/repair", { body: {} }), "Display repaired");
}

function detailsCard(st) {
  const hw = st && st.hardware;
  if (!st || !st.connected || !hw) return [h("div", { class: "card-head" }, h("h2", {}, "Display details")), h("p", { class: "muted" }, "Connect to see firmware and compatibility.")];
  const compat = hw.compatibility;
  const caps = hw.capabilities || {};
  return [
    h("div", { class: "card-head" }, h("h2", {}, "Display details")),
    h("dl", { class: "kv" },
      h("dt", {}, "Model"), h("dd", {}, hw.model || "Unknown"),
      h("dt", {}, "Firmware"), h("dd", {}, hw.firmware || "Unknown"),
      h("dt", {}, "Resolution"), h("dd", {}, hw.resolution),
      h("dt", {}, "Compatibility"), h("dd", {}, compat ? [h("span", { class: `badge ${compat.status}` }, compat.status), " ", compat.name] : "Not in the compatibility list yet"),
      h("dt", {}, "Reports"), h("dd", {}, [caps.ble_password && "password", caps.remote_control && "remote", caps.high_speed_stream && "high-speed", ...(caps.fonts || []).map((f) => `font ${f}`)].filter(Boolean).join(", ") || "—")),
    compat ? null : h("p", { class: "muted small" }, "Untested firmware. Basic features may work; please report what you find (Developer → Compatibility)."),
  ];
}

function scanCard() {
  const list = h("div", { class: "list" });
  const all = h("input", { type: "checkbox", id: "scanAll" });
  const btn = h("button", { class: "btn primary" }, icon("i-bt"), "Scan");
  const doScan = async () => {
    btn.disabled = true;
    list.replaceChildren(h("p", { class: "muted" }, "Scanning for 5 seconds…"));
    try {
      const r = await api(`/api/scan?timeout=5${all.checked ? "&all=1" : ""}`);
      const devs = r.devices || [];
      list.replaceChildren(...(devs.length ? devs.map(deviceRow) : [h("p", { class: "muted" }, "No displays found. Check USB power, close the LOY phone app, then scan again.")]));
    } catch (_) {
      list.replaceChildren(h("p", { class: "muted" }, "Scan failed. Is Bluetooth on, and does LOY Pixel have Bluetooth permission?"));
    } finally { btn.disabled = false; }
  };
  btn.onclick = doScan;
  return [
    h("div", { class: "card-head" }, h("h2", {}, "Find displays"),
      h("div", { class: "row" }, h("label", { class: "row small muted", for: "scanAll" }, all, "Show all Bluetooth devices"), btn)),
    list,
    h("div", { class: "row", style: "margin-top:12px" },
      h("button", { class: "btn", onclick: (e) => act(e.currentTarget, () => api("/api/connect", { body: { mock: true } }), "Simulator connected") }, "Use the simulator instead")),
  ];
}

function deviceRow(d) {
  return h("div", { class: "list-item" },
    h("div", { class: "grow" }, h("div", { class: "title" }, d.name || "Unnamed device"), h("div", { class: "sub mono" }, `${d.address} · ${d.rssi ?? "?"} dBm`)),
    h("button", { class: "btn primary sm", onclick: async (e) => {
      const res = await act(e.currentTarget, () => api("/api/connect", { body: { address: d.address, name: d.name } }));
      if (res) toast(`Connected to ${d.name || d.address}`, "ok");
    } }, "Connect"));
}
