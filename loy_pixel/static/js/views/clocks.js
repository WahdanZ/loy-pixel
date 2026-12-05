// Clocks: hardware-ticking clock faces (the display keeps time on its own), the firmware clock and the weather clock.
import { api, h, icon, store, toast, connected, viewHead, act } from "../core.js";

export const CLOCK_SHAPES = [
  ["hw_neon_ring", "Neon Ring"], ["hw_synthwave_sun", "Synthwave Sunset"], ["hw_retro_hud", "Sci-Fi HUD"],
  ["hw_matrix_terminal", "Terminal"], ["hw_handheld_retro", "Retro Handheld LCD"], ["hw_galaxy_stars", "Starlit Night"],
  ["hw_arcade_cabinet", "Arcade Scoreboard"], ["hw_heart_bezel", "Heartbeat"], ["hw_gradient_pill", "Gradient Pill"],
  ["hw_flip_cards", "Flip Cards"], ["hw_cyber_frame", "Cyber Frame"], ["hw_stacked", "Giant Stacked"],
  ["hw_seconds", "HH:MM + Seconds"], ["hw_date_time", "Date + Time"], ["hw_minimal", "Minimal"], ["hw_minimal_big", "Minimal Big"],
];

const BG_GIFS = [["", "Clock artwork"], ["03_matrix_rain.gif", "Matrix rain"], ["04_retro_fire.gif", "Retro fire"], ["05_rainbow_wave.gif", "Rainbow wave"], ["08_starfield_warp.gif", "Starfield"], ["07_equalizer_bars.gif", "Equalizer"]];

export async function render(el) {
  const sel = { shape: "hw_neon_ring" };
  const color = h("input", { type: "color", value: "#05d9e8", "aria-label": "Digit colour" });
  const accent = h("input", { type: "color", value: "#ff2a6d", "aria-label": "Accent colour" });
  const bgGif = h("select", { "aria-label": "Background" }, ...BG_GIFS.map(([v, l]) => h("option", { value: v }, l)));
  const bgMode = h("select", { "aria-label": "Background placement" }, h("option", { value: "behind" }, "Behind the digits"), h("option", { value: "mask" }, "Inside the digits"));
  const gallery = h("div", { class: "tiles" });
  const previewUrl = (shape) => `/api/hw_clock_preview/${shape}?color=${encodeURIComponent(color.value)}&accent=${encodeURIComponent(accent.value)}`;

  const paint = () => gallery.replaceChildren(...CLOCK_SHAPES.map(([id, label]) => h("button", {
    class: `tile${sel.shape === id ? " active" : ""}`, "aria-pressed": String(sel.shape === id),
    onclick: () => { sel.shape = id; paint(); },
  }, h("div", { class: "led" }, h("img", { src: previewUrl(id), alt: "", loading: "lazy" })), h("span", { class: "t-name" }, label))));
  let t; const later = () => { clearTimeout(t); t = setTimeout(paint, 250); };
  color.oninput = later; accent.oninput = later;

  const send = (e) => {
    if (!connected()) { toast("Connect a display first", "error"); return; }
    act(e.currentTarget, () => api("/api/hw_text_clock", { body: { shape: sel.shape, color: color.value, accent: accent.value, bg_gif: bgGif.value, bg_mode: bgMode.value } }), "Clock sent: it now keeps time on its own");
  };

  el.append(
    viewHead("Clocks", "Clock faces that keep ticking on the display, even when this computer is off."),
    h("div", { class: "card" },
      h("div", { class: "row" }, h("label", { class: "row small" }, color, "Digits"), h("label", { class: "row small" }, accent, "Accent"),
        h("div", { style: "min-width:180px" }, bgGif), h("div", { style: "min-width:180px" }, bgMode), h("span", { class: "spacer" }),
        h("button", { class: "btn primary", onclick: send }, icon("i-send"), "Send clock")),
      h("p", { class: "muted small", style: "margin:10px 0 0" }, "LOY Pixel sets the display's clock from this computer, then the display counts the time itself.")),
    h("div", { style: "margin-top:16px" }, gallery),
    h("div", { class: "grid-2", style: "margin-top:16px" }, firmwareClock(), weatherCard()));
  paint();
}

function firmwareClock() {
  const style = h("select", { "aria-label": "Clock style" }, ...[[0, "24-hour"], [1, "12-hour"]].map(([v, l]) => h("option", { value: v }, l)));
  return h("div", { class: "card stack" }, h("h2", {}, "Built-in clock"),
    h("p", { class: "muted small" }, "The display's own factory clock face."),
    style,
    h("div", {}, h("button", { class: "btn", onclick: (e) => {
      if (!connected()) { toast("Connect a display first", "error"); return; }
      act(e.currentTarget, () => api("/api/control", { body: { action: "clock", style: Number(style.value) } }), "Built-in clock on");
    } }, "Show built-in clock")));
}

function weatherCard() {
  const s = store.settings || {};
  const city = h("input", { type: "text", value: s.weather_city || "", placeholder: "City, e.g. Berlin", maxlength: 80, "aria-label": "City" });
  return h("div", { class: "card stack" }, h("h2", {}, "Weather clock"),
    h("div", { class: "callout info small" }, "Optional and off until you use it. Sends only the city name to open-meteo.com to look up the weather. While it is on the display it refreshes every ", String(s.weather_refresh_min || 30), " minutes."),
    h("label", { class: "field" }, "City", city),
    h("div", {}, h("button", { class: "btn", onclick: (e) => {
      if (!city.value.trim()) { toast("Enter a city first", "error"); return; }
      if (!connected()) { toast("Connect a display first", "error"); return; }
      act(e.currentTarget, () => api("/api/weather_clock", { body: { city: city.value.trim() } }), "Weather clock sent");
    } }, "Show weather clock")));
}
