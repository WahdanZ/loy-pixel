// Developer: diagnostics, packet monitor, program inspector, transfer profiles, benchmark, compatibility, local API.
import { api, h, store, toast, connected, viewHead, act, seg, confirmDialog } from "../core.js";

let tab = "diag";

export async function render(el) {
  const body = h("div", { style: "margin-top:16px" });
  let stop = null;
  const tabs = [["diag", "Diagnostics"], ["packets", "Packets"], ["programs", "Programs"], ["transfer", "Transfer"], ["compat", "Compatibility"], ["api", "Local API"]];
  const draw = () => { if (stop) stop(); stop = null; body.replaceChildren(); stop = ({ diag, packets, programs, transfer, compat, localApi })[tab === "api" ? "localApi" : tab](body) || null; };
  el.append(viewHead("Developer", "Tools for debugging, research and automation."), seg(tabs, tab, (t) => { tab = t; draw(); }), body);
  draw();
  return () => { if (stop) stop(); };
}

function pre(obj) { return h("pre", { class: "log" }, typeof obj === "string" ? obj : JSON.stringify(obj, null, 2)); }

function diag(box) {
  const out = h("div");
  const load = async () => {
    const d = await api("/api/diagnostics");
    out.replaceChildren(...[h("div", { class: "grid-2" },
      h("div", { class: "card" }, h("h2", {}, "Link"), h("dl", { class: "kv", style: "margin-top:10px" },
        h("dt", {}, "Mode"), h("dd", {}, d.status.mode || "—"),
        h("dt", {}, "Transfer profile"), h("dd", {}, d.profile),
        h("dt", {}, "MTU"), h("dd", {}, String(d.negotiated_mtu ?? "—")),
        h("dt", {}, "RSSI"), h("dd", {}, d.last_rssi != null ? `${d.last_rssi} dBm` : "—"),
        h("dt", {}, "Last speed"), h("dd", {}, d.last_measured_bps ? `${Math.round(d.last_measured_bps)} B/s` : "—"),
        h("dt", {}, "Service"), h("dd", { class: "mono" }, d.uuids.service),
        h("dt", {}, "Write / notify"), h("dd", { class: "mono" }, `${d.uuids.write} / ${d.uuids.notify}`))),
      h("div", { class: "card" }, h("h2", {}, "Device info"), pre(d.status.device_info || {}))),
      d.transfer_errors && d.transfer_errors.length ? h("div", { class: "card" }, h("h2", {}, "Recent transfer errors"), pre(d.transfer_errors)) : null,
      h("div", { class: "card" }, h("div", { class: "card-head" }, h("h2", {}, "Full status"),
        h("button", { class: "btn sm", onclick: () => navigator.clipboard.writeText(JSON.stringify(d, null, 2)).then(() => toast("Copied", "ok")) }, "Copy for a bug report")), pre(d.status))].filter(Boolean));
  };
  box.append(h("div", { class: "row" }, h("button", { class: "btn sm", onclick: load }, "Refresh")), h("div", { style: "margin-top:12px" }, out));
  load();
}

function packets(box) {
  const log = h("div", { class: "log", style: "max-height:560px" });
  let paused = false;
  const pauseBtn = h("button", { class: "btn sm", onclick: () => { paused = !paused; pauseBtn.textContent = paused ? "Resume" : "Pause"; } }, "Pause");
  const load = async () => {
    if (paused) return;
    const d = await api("/api/packets", { quiet: true }).catch(() => null);
    if (!d) return;
    log.replaceChildren(...d.packets.slice(0, 200).map((p) => h("div", { class: p.dir === "TX" ? "tx" : "rx" },
      `${new Date(p.ts * 1000).toLocaleTimeString()} ${p.dir} ${p.len}B ${p.hex}${p.decoded ? `\n    ${JSON.stringify(p.decoded)}` : ""}`)));
  };
  box.append(h("div", { class: "row" }, h("span", { class: "muted small" }, "Newest first. TX = sent to the display, RX = its reply."), h("span", { class: "spacer" }), pauseBtn), h("div", { style: "margin-top:10px" }, log));
  load();
  const t = setInterval(load, 1500);
  return () => clearInterval(t);
}

function programs(box) {
  const out = h("div");
  const load = async (e) => {
    if (!connected()) { out.replaceChildren(h("p", { class: "muted" }, "Connect a display first.")); return; }
    const d = await act(e && e.currentTarget, () => api("/api/programs?max=12"));
    if (!d) return;
    out.replaceChildren(
      h("div", { class: "callout warn small" }, d.note),
      h("table", { class: "data", style: "margin-top:12px" },
        h("thead", {}, h("tr", {}, h("th", {}, "Slot"), h("th", {}, "Role"), h("th", {}, "Holds content"), h("th", {}, "Showing"), h("th", {}, "Key"))),
        h("tbody", {}, d.programs.map((p) => h("tr", {}, h("td", {}, String(p.id_pro)), h("td", {}, p.role), h("td", {}, p.occupied ? "yes" : "—"), h("td", {}, p.visible ? "●" : ""), h("td", { class: "mono" }, p.occupied ? `${p.key.slice(0, 12)}…` : ""))))),
      h("h3", { style: "margin-top:14px" }, "Play queue"), pre(d.play_queue || "—"));
  };
  box.append(h("div", { class: "card" },
    h("p", { class: "muted small" }, "Asks the display which program slots hold content. Read-only. Slots 1–2 are LOY Pixel's double buffer, 3 is for alerts, 4–8 are reserved for on-display schedules, 9 for benchmarks."),
    h("div", { class: "row" }, h("button", { class: "btn", onclick: load }, "Read programs"),
      h("button", { class: "btn danger", onclick: async (e) => {
        if (!connected()) return;
        if (!(await confirmDialog({ title: "Delete every program?", body: "Erases all programs stored on the display. The display goes blank until you send something new.", ok: "Delete all", danger: true }))) return;
        act(e.currentTarget, () => api("/api/control", { body: { action: "delete_all" } }), "All programs deleted");
      } }, "Delete all programs")),
    h("div", { style: "margin-top:12px" }, out)));
}

function transfer(box) {
  const out = h("div");
  const bench = h("div");
  const load = async () => {
    const d = await api("/api/ble_profile");
    out.replaceChildren(h("table", { class: "data" },
      h("thead", {}, h("tr", {}, h("th", {}, "Profile"), h("th", {}, "Window"), h("th", {}, "Chunk"), h("th", {}, "Speed"), h("th", {}, "Status"), h("th", {}))),
      h("tbody", {}, Object.entries(d.profiles).map(([k, p]) => h("tr", {},
        h("td", {}, h("b", {}, k), h("div", { class: "muted small" }, p.description)),
        h("td", {}, String(p.swnd_max)), h("td", {}, String(p.ble_chunk_size)), h("td", {}, `~${Math.round(p.estimated_bps)} B/s`),
        h("td", {}, p.blocked_on_hardware ? h("span", { class: "badge broken" }, "simulator only") : p.hardware_verified ? h("span", { class: "badge verified" }, "verified") : h("span", { class: "badge static" }, "untested")),
        h("td", {}, d.current === k ? h("b", {}, "current") : h("button", { class: "btn sm", onclick: async () => { await api("/api/ble_profile", { body: { profile: k } }); load(); } }, "Use")))))));
  };
  const size = h("select", { "aria-label": "Benchmark size" }, ...[1024, 4096, 8192, 16384].map((b) => h("option", { value: b, selected: b === 4096 }, `${b / 1024} KB`)));
  box.append(
    h("div", { class: "callout warn small" }, "This display only works reliably with stop-and-wait transfers (window = 1). Profiles with a larger window froze its Bluetooth receiver until a USB power cycle, so LOY Pixel refuses them on real hardware."),
    h("div", { class: "card", style: "margin-top:12px" }, h("h2", {}, "Transfer profiles"), out),
    h("div", { class: "card" }, h("h2", {}, "Benchmark"), h("p", { class: "muted small" }, "Sends a test program to slot 9 and measures throughput."),
      h("div", { class: "row" }, h("div", { style: "width:120px" }, size), h("button", { class: "btn", onclick: async (e) => {
        if (!connected()) { toast("Connect a display first", "error"); return; }
        const r = await act(e.currentTarget, () => api("/api/benchmark", { body: { bytes: Number(size.value) } }));
        if (r) bench.replaceChildren(pre(r));
      } }, "Run benchmark")), bench));
  load();
}

function compat(box) {
  api("/api/compatibility").then((d) => {
    box.append(
      h("p", { class: "muted small" }, "verified = tested by LOY Pixel maintainers on that firmware · reported = another open-source project reports it · static = only known from reading the vendor app · broken = known not to work."),
      ...d.displays.map((x) => h("div", { class: "card" },
        h("div", { class: "card-head" }, h("h2", {}, x.name), h("span", { class: `badge ${x.status}` }, x.status)),
        h("p", { class: "muted small" }, x.notes),
        h("table", { class: "data" }, h("tbody", {}, Object.entries(x.features).map(([f, s]) => h("tr", {}, h("td", {}, f.replaceAll("_", " ")), h("td", {}, h("span", { class: `badge ${s}` }, s)))))))),
      h("div", { class: "card" }, h("h2", {}, "Not compatible"), h("div", { class: "list" }, d.not_compatible.map((n) => h("div", { class: "list-item" }, h("div", { class: "grow" }, h("div", { class: "title" }, n.name), h("div", { class: "sub" }, n.reason)))))),
      h("p", { class: "muted small" }, "Tested another display? Open an issue with the Diagnostics output: ", h("a", { href: "https://github.com/WahdanZ/loy-pixel/issues/new", target: "_blank", rel: "noopener" }, "report compatibility"), "."));
  });
}

function localApi(box) {
  const base = location.origin;
  const ex = (title, cmd) => h("div", { class: "card" }, h("h3", {}, title), h("pre", { class: "log" }, cmd));
  box.append(
    h("p", { class: "muted" }, "LOY Pixel listens on this computer only (unless you allow Wi-Fi access). Scripts, shortcuts and home-automation tools can call it. Full reference: docs/api.md."),
    ex("Show an alert", `curl -X POST ${base}/api/notify \\\n  -H 'Content-Type: application/json' \\\n  -d '{"title":"BUILD","subtitle":"PASSED","style":"success","duration_s":10}'`),
    ex("Send a GIF from the pack", `curl -X POST ${base}/api/gif_pack/send \\\n  -H 'Content-Type: application/json' -d '{"file":"03_matrix_rain.gif"}'`),
    ex("Scrolling text", `curl -X POST ${base}/api/send_text \\\n  -H 'Content-Type: application/json' -d '{"text":"HELLO","color":"#ffd23f","scroll":"left"}'`),
    ex("Brightness", `curl -X POST ${base}/api/control \\\n  -H 'Content-Type: application/json' -d '{"action":"brightness","level":6}'`),
    ex("Command line", "python -m loy_pixel send-gif 03_matrix_rain.gif\npython -m loy_pixel text \"HELLO\"\npython -m loy_pixel --help"));
}
