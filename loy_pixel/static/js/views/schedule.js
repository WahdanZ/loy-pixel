// Schedule: weekly rules run by LOY Pixel, a playlist, and the display's own timers.
import { api, h, icon, store, toast, connected, viewHead, act, confirmDialog } from "../core.js";
import { CLOCK_SHAPES } from "./clocks.js";

const DAYS = [["mon", "Mon"], ["tue", "Tue"], ["wed", "Wed"], ["thu", "Thu"], ["fri", "Fri"], ["sat", "Sat"], ["sun", "Sun"]];
const KINDS = [["gif", "Show a GIF"], ["hw_clock", "Show a clock"], ["power_off", "Turn the display off"]];

export async function render(el) {
  const rulesCard = h("div", { class: "card" });
  const playlistCard = h("div", { class: "card" });
  const deviceCard = h("div", { class: "card" });
  el.append(viewHead("Schedule", "Change what's on the display through the week. Rules run while LOY Pixel is running."), rulesCard, playlistCard, deviceCard);
  let data = await api("/api/work_schedule");
  const reload = async () => { data = await api("/api/work_schedule"); paintRules(); };
  const save = async (patch) => { data = await api("/api/work_schedule", { body: patch }); paintRules(); };

  function targetLabel(r) {
    if (r.kind === "power_off") return "Display off";
    if (r.kind === "hw_clock") return (CLOCK_SHAPES.find(([id]) => id === r.target) || [, r.target])[1] + " clock";
    return (data.gif_labels && data.gif_labels[r.target]) || r.target;
  }

  function paintRules() {
    const on = !!data.enabled;
    rulesCard.replaceChildren(
      h("div", { class: "card-head" },
        h("div", {}, h("h2", {}, "Weekly rules"), h("div", { class: "muted small" }, `Now: ${data.now}${data.matched_rule ? ` · matching “${data.matched_rule.name}”` : ""}`)),
        h("label", { class: "row" }, h("input", { type: "checkbox", checked: on, onchange: (e) => save({ enabled: e.target.checked }) }), h("b", {}, on ? "On" : "Off"))),
      data.rules.length
        ? h("div", { class: "list" }, data.rules.map((r, i) => h("div", { class: "list-item" },
            h("input", { type: "checkbox", checked: r.enabled, "aria-label": `Enable ${r.name}`, onchange: (e) => { const rules = data.rules.slice(); rules[i] = { ...r, enabled: e.target.checked }; save({ rules }); } }),
            h("div", { class: "grow" },
              h("div", { class: "title" }, r.name, data.active_rule_id === r.id ? h("span", { class: "badge verified", style: "margin-left:8px" }, "active") : null),
              h("div", { class: "sub" }, `${r.start}–${r.end} · ${r.days.length === 7 ? "Every day" : r.days.map((d) => d[0].toUpperCase() + d.slice(1)).join(", ")} · ${targetLabel(r)}${r.brightness ? ` · brightness ${r.brightness}` : ""}`)),
            h("button", { class: "btn sm", onclick: () => editRule(r, i) }, "Edit"),
            h("button", { class: "btn sm", onclick: (e) => { if (!connected()) { toast("Connect a display first", "error"); return; } act(e.currentTarget, () => api("/api/work_schedule/test_rule", { body: { rule: r } }), `Showing “${r.name}”`); } }, "Try"),
            h("button", { class: "btn sm danger", "aria-label": `Delete ${r.name}`, onclick: async () => {
              if (!(await confirmDialog({ title: `Delete “${r.name}”?`, body: "The rule is removed from your schedule.", ok: "Delete", danger: true }))) return;
              save({ rules: data.rules.filter((_, j) => j !== i) });
            } }, icon("i-trash")))))
        : h("p", { class: "muted" }, "No rules yet."),
      h("div", { class: "row", style: "margin-top:14px" },
        h("button", { class: "btn primary", onclick: () => editRule(null, -1) }, icon("i-plus"), "Add rule"),
        h("button", { class: "btn", onclick: (e) => { if (!connected()) { toast("Connect a display first", "error"); return; } act(e.currentTarget, () => api("/api/work_schedule/apply", { body: {} }), "Applied the current rule"); } }, "Apply now"),
        h("span", { class: "spacer" }),
        h("select", { "aria-label": "Load a preset", onchange: async (e) => {
          const p = e.target.value; e.target.value = "";
          if (!p) return;
          if (!(await confirmDialog({ title: "Replace your rules?", body: "Loading a preset replaces all current rules.", ok: "Load preset" }))) return;
          data = await api("/api/work_schedule/preset", { body: { preset: p } }); paintRules();
        } }, h("option", { value: "" }, "Load a preset…"), h("option", { value: "workday" }, "Workday"), h("option", { value: "minimal_clock" }, "Clock only"), h("option", { value: "creator" }, "Creator"))));
  }

  function editRule(rule, idx) {
    const r = rule ? { ...rule } : { name: "New rule", enabled: true, days: ["mon", "tue", "wed", "thu", "fri"], start: "09:00", end: "17:00", kind: "gif", target: data.available_gifs[0] || "", brightness: null };
    const name = h("input", { type: "text", value: r.name, maxlength: 60 });
    const start = h("input", { type: "time", value: r.start });
    const end = h("input", { type: "time", value: r.end });
    const kind = h("select", {}, ...KINDS.map(([v, l]) => h("option", { value: v, selected: v === r.kind }, l)));
    const target = h("select");
    const fillTargets = () => {
      const opts = kind.value === "gif" ? data.available_gifs.map((g) => [g, (data.gif_labels && data.gif_labels[g]) || g]) : kind.value === "hw_clock" ? CLOCK_SHAPES : [];
      target.replaceChildren(...opts.map(([v, l]) => h("option", { value: v, selected: v === r.target }, l)));
      target.disabled = !opts.length;
    };
    kind.onchange = fillTargets; fillTargets();
    const bri = h("input", { type: "number", min: 1, max: 15, value: r.brightness ?? "", placeholder: "unchanged" });
    const days = new Set(r.days);
    const dayBtns = h("div", { class: "seg" });
    const paintDays = () => dayBtns.replaceChildren(...DAYS.map(([k, l]) => h("button", { type: "button", "aria-pressed": String(days.has(k)), onclick: () => { days.has(k) ? days.delete(k) : days.add(k); paintDays(); } }, l)));
    paintDays();
    const dlg = h("dialog", { "aria-labelledby": "ruleTitle" },
      h("h2", { id: "ruleTitle" }, rule ? "Edit rule" : "New rule"),
      h("div", { class: "stack" },
        h("label", { class: "field" }, "Name", name), dayBtns,
        h("div", { class: "grid-2" }, h("label", { class: "field" }, "From", start), h("label", { class: "field" }, "Until", end)),
        h("label", { class: "field" }, "What to do", kind), h("label", { class: "field" }, "Which", target),
        h("label", { class: "field" }, "Brightness (1–15, optional)", bri),
        h("p", { class: "muted small" }, "An end time earlier than the start runs overnight into the next day.")),
      h("div", { class: "row end", style: "margin-top:16px" },
        h("button", { class: "btn", onclick: () => dlg.close() }, "Cancel"),
        h("button", { class: "btn primary", onclick: async () => {
          const out = { ...r, name: name.value, start: start.value, end: end.value, kind: kind.value, target: kind.value === "power_off" ? "" : target.value, brightness: bri.value ? Number(bri.value) : null, days: DAYS.map(([k]) => k).filter((k) => days.has(k)) };
          const rules = data.rules.slice();
          if (idx >= 0) rules[idx] = out; else rules.push(out);
          try { await save({ rules }); dlg.close(); toast("Schedule saved", "ok"); } catch (_) { /* toast shown */ }
        } }, "Save")));
    dlg.addEventListener("close", () => dlg.remove());
    document.body.append(dlg);
    dlg.showModal();
  }

  paintRules();
  paintPlaylist(playlistCard, data);
  paintDevice(deviceCard);
  const off = (e) => reload();
  window.addEventListener("loy:schedule_update", off);
  return () => window.removeEventListener("loy:schedule_update", off);
}

function paintPlaylist(box, data) {
  const s = store.settings || {};
  const items = (s.playlist_items || []).slice();
  const interval = h("input", { type: "number", min: 10, max: 1440, value: s.playlist_interval_min || 30, "aria-label": "Minutes per item" });
  const add = h("select", { "aria-label": "Add a GIF" }, h("option", { value: "" }, "Add a GIF…"), ...data.available_gifs.map((g) => h("option", { value: g }, (data.gif_labels && data.gif_labels[g]) || g)));
  const saveS = async (patch) => { const r = await api("/api/settings", { body: patch }); store.set({ settings: r.settings }); paintPlaylist(box, data); };
  add.onchange = () => { if (!add.value) return; items.push({ kind: "gif", target: add.value, label: add.selectedOptions[0].textContent }); saveS({ playlist_items: items }); };
  interval.onchange = () => saveS({ playlist_interval_min: Number(interval.value) });
  box.replaceChildren(
    h("div", { class: "card-head" }, h("div", {}, h("h2", {}, "Playlist"), h("div", { class: "muted small" }, "Rotates through items while no weekly rule is active.")),
      h("label", { class: "row" }, h("input", { type: "checkbox", checked: !!s.playlist_enabled, onchange: (e) => saveS({ playlist_enabled: e.target.checked }) }), h("b", {}, s.playlist_enabled ? "On" : "Off"))),
    items.length ? h("div", { class: "list" }, items.map((it, i) => h("div", { class: "list-item" },
      h("img", { src: `/gifs/${encodeURIComponent(it.target)}`, alt: "", width: 40, height: 40, style: "image-rendering:pixelated;border-radius:6px;background:#000" }),
      h("div", { class: "grow title" }, it.label),
      h("button", { class: "btn sm danger", "aria-label": `Remove ${it.label}`, onclick: () => { items.splice(i, 1); saveS({ playlist_items: items }); } }, icon("i-trash"))))) : h("p", { class: "muted" }, "Empty. Add a few GIFs."),
    h("div", { class: "row", style: "margin-top:12px" }, h("div", { style: "min-width:220px" }, add), h("label", { class: "row small" }, "Minutes per item", h("div", { style: "width:100px" }, interval))),
    h("p", { class: "muted small" }, "Minimum 10 minutes: each change is written to the display's flash memory, which wears with use."));
}

function paintDevice(box) {
  const pOn = h("input", { type: "time", value: "08:00", "aria-label": "Power on time" });
  const pOff = h("input", { type: "time", value: "23:00", "aria-label": "Power off time" });
  const b1t = h("input", { type: "time", value: "08:00" }), b1 = h("input", { type: "number", min: 1, max: 15, value: 12 });
  const b2t = h("input", { type: "time", value: "21:00" }), b2 = h("input", { type: "number", min: 1, max: 15, value: 3 });
  const need = () => { if (!connected()) { toast("Connect a display first", "error"); return true; } return false; };
  box.replaceChildren(
    h("div", { class: "card-head" }, h("h2", {}, "Display timers"), h("span", { class: "badge static" }, "experimental")),
    h("p", { class: "muted small" }, "These timers are stored on the display and run even when this computer is off. They come from reading the vendor app and have not been tested on hardware by LOY Pixel yet."),
    h("div", { class: "grid-2" },
      h("div", { class: "stack" }, h("h3", {}, "Auto power"), h("div", { class: "grid-2" }, h("label", { class: "field" }, "On at", pOn), h("label", { class: "field" }, "Off at", pOff)),
        h("div", {}, h("button", { class: "btn", onclick: (e) => { if (need()) return; act(e.currentTarget, () => api("/api/control", { body: { action: "power_schedule", periods: [`${pOn.value}-${pOff.value}`] } }), "Power timer saved on the display"); } }, "Save power timer"))),
      h("div", { class: "stack" }, h("h3", {}, "Auto brightness"),
        h("div", { class: "grid-2" }, h("label", { class: "field" }, "From", b1t), h("label", { class: "field" }, "Level", b1)),
        h("div", { class: "grid-2" }, h("label", { class: "field" }, "From", b2t), h("label", { class: "field" }, "Level", b2)),
        h("div", {}, h("button", { class: "btn", onclick: (e) => { if (need()) return; act(e.currentTarget, () => api("/api/control", { body: { action: "brightness_schedule", entries: [{ time: b1t.value, level: Number(b1.value) }, { time: b2t.value, level: Number(b2.value) }] } }), "Brightness timer saved on the display"); } }, "Save brightness timer")))));
}
