// Studio: pixel editor with animation frames, text, photo/video, effects, QR, games and timers.
import { api, h, icon, toast, connected, viewHead, act, fileToBase64, bytesToB64, seg } from "../core.js";

const W = 64, H = 64;
let mode = "draw";

export async function render(el) {
  const editId = decodeURIComponent((location.hash.split("/")[2] || ""));
  if (editId) mode = "draw";
  const body = h("div", { style: "margin-top:16px" });
  const tabs = h("div");
  const modes = [["draw", "Draw & animate"], ["text", "Text"], ["media", "Photo & video"], ["effects", "Effects"], ["qr", "QR code"], ["play", "Games & timers"]];
  const drawTabs = () => tabs.replaceChildren(seg(modes, mode, (m) => { mode = m; draw(); }));
  let stop = null;
  const draw = () => {
    if (stop) { stop(); stop = null; }
    body.replaceChildren();
    stop = ({ draw: drawMode, text: textMode, media: mediaMode, effects: effectsMode, qr: qrMode, play: playMode })[mode](body, editId) || null;
  };
  el.append(viewHead("Studio", "Make something for your display."), tabs, body);
  drawTabs();
  draw();
  return () => { if (stop) stop(); };
}

const needDisplay = () => { if (!connected()) { toast("Connect a display first", "error"); return true; } return false; };

// ======================================================================
// Draw & animate
// ======================================================================

const PALETTE = ["#000000", "#ffffff", "#ff2a6d", "#ff7a00", "#ffd23f", "#3ee07a", "#05d9e8", "#3d5afe",
  "#9b5de5", "#f15bb5", "#8d6e63", "#607d8b", "#b71c1c", "#1b5e20", "#0d47a1", "#4a148c"];

function blank() { return new Uint8Array(W * H * 3); }

function drawMode(box, editId) {
  const st = { frames: [blank()], cur: 0, color: "#05d9e8", tool: "pen", undo: [], name: "Untitled", id: null, delay: 120, onion: true };
  const cvs = h("canvas", { width: W * 8, height: H * 8, "aria-label": "Pixel canvas, 64 by 64" });
  const ctx = cvs.getContext("2d");
  const framesBar = h("div", { class: "frames", role: "list" });
  const colorIn = h("input", { type: "color", value: st.color, "aria-label": "Custom colour" });
  const pal = h("div", { class: "palette" });
  const tools = h("div", { class: "tools" });
  const nameIn = h("input", { type: "text", value: st.name, "aria-label": "Artwork name", maxlength: 80 });
  const speed = h("input", { type: "range", min: 40, max: 1000, step: 20, value: st.delay, "aria-label": "Frame delay" });

  const hex = (c) => [parseInt(c.slice(1, 3), 16), parseInt(c.slice(3, 5), 16), parseInt(c.slice(5, 7), 16)];
  const frame = () => st.frames[st.cur];
  const pushUndo = () => { st.undo.push({ i: st.cur, data: frame().slice() }); if (st.undo.length > 60) st.undo.shift(); };

  function paint() {
    const img = ctx.createImageData(W, H);
    const f = frame();
    const prev = st.onion && st.cur > 0 ? st.frames[st.cur - 1] : null;
    for (let p = 0, j = 0; p < f.length; p += 3, j += 4) {
      let r = f[p], g = f[p + 1], b = f[p + 2];
      if (prev && !r && !g && !b) { r = prev[p] >> 2; g = prev[p + 1] >> 2; b = prev[p + 2] >> 2; }
      img.data[j] = r; img.data[j + 1] = g; img.data[j + 2] = b; img.data[j + 3] = 255;
    }
    const off = new OffscreenCanvas(W, H);
    off.getContext("2d").putImageData(img, 0, 0);
    ctx.imageSmoothingEnabled = false;
    ctx.drawImage(off, 0, 0, W * 8, H * 8);
    ctx.strokeStyle = "rgba(255,255,255,0.05)";
    ctx.beginPath();
    for (let i = 0; i <= W; i += 8) { ctx.moveTo(i * 8, 0); ctx.lineTo(i * 8, H * 8); ctx.moveTo(0, i * 8); ctx.lineTo(W * 8, i * 8); }
    ctx.stroke();
    paintFrames();
  }

  function thumb(f) {
    const c = h("canvas", { width: W, height: H });
    const img = c.getContext("2d").createImageData(W, H);
    for (let p = 0, j = 0; p < f.length; p += 3, j += 4) { img.data[j] = f[p]; img.data[j + 1] = f[p + 1]; img.data[j + 2] = f[p + 2]; img.data[j + 3] = 255; }
    c.getContext("2d").putImageData(img, 0, 0);
    return c;
  }

  function paintFrames() {
    framesBar.replaceChildren(...st.frames.map((f, i) => h("button", { class: "frame", role: "listitem", "aria-label": `Frame ${i + 1}`, "aria-current": String(i === st.cur), onclick: () => { st.cur = i; paint(); } }, thumb(f))),
      h("button", { class: "btn sm", onclick: () => { st.frames.splice(st.cur + 1, 0, frame().slice()); st.cur++; paint(); }, title: "Duplicate frame" }, icon("i-plus"), "Frame"));
  }

  function set(x, y, rgb) {
    if (x < 0 || y < 0 || x >= W || y >= H) return;
    const i = (y * W + x) * 3; const f = frame();
    f[i] = rgb[0]; f[i + 1] = rgb[1]; f[i + 2] = rgb[2];
  }

  function fill(x, y, rgb) {
    const f = frame(); const i0 = (y * W + x) * 3;
    const target = [f[i0], f[i0 + 1], f[i0 + 2]];
    if (target.every((v, k) => v === rgb[k])) return;
    const stack = [[x, y]];
    while (stack.length) {
      const [cx, cy] = stack.pop();
      if (cx < 0 || cy < 0 || cx >= W || cy >= H) continue;
      const i = (cy * W + cx) * 3;
      if (f[i] !== target[0] || f[i + 1] !== target[1] || f[i + 2] !== target[2]) continue;
      f[i] = rgb[0]; f[i + 1] = rgb[1]; f[i + 2] = rgb[2];
      stack.push([cx + 1, cy], [cx - 1, cy], [cx, cy + 1], [cx, cy - 1]);
    }
  }

  let down = false, last = null;
  const pos = (e) => { const r = cvs.getBoundingClientRect(); return [Math.floor((e.clientX - r.left) / r.width * W), Math.floor((e.clientY - r.top) / r.height * H)]; };
  const apply = (x, y) => {
    if (st.tool === "pick") { const i = (y * W + x) * 3, f = frame(); st.color = "#" + [f[i], f[i + 1], f[i + 2]].map((v) => v.toString(16).padStart(2, "0")).join(""); colorIn.value = st.color; st.tool = "pen"; paintTools(); paintPal(); return; }
    if (st.tool === "fill") { fill(x, y, hex(st.color)); return; }
    const rgb = st.tool === "erase" ? [0, 0, 0] : hex(st.color);
    if (last) { // line from last point so fast strokes have no gaps
      const [x0, y0] = last; const n = Math.max(Math.abs(x - x0), Math.abs(y - y0));
      for (let s = 0; s <= n; s++) set(Math.round(x0 + (x - x0) * s / (n || 1)), Math.round(y0 + (y - y0) * s / (n || 1)), rgb);
    } else set(x, y, rgb);
    last = [x, y];
  };
  cvs.addEventListener("pointerdown", (e) => { cvs.setPointerCapture(e.pointerId); down = true; last = null; pushUndo(); apply(...pos(e)); paint(); });
  cvs.addEventListener("pointermove", (e) => { if (down && st.tool !== "fill" && st.tool !== "pick") { apply(...pos(e)); paint(); } });
  cvs.addEventListener("pointerup", () => { down = false; last = null; });

  const paintPal = () => pal.replaceChildren(...PALETTE.map((c) => h("button", { style: `background:${c}`, "aria-label": `Colour ${c}`, "aria-pressed": String(st.color === c), onclick: () => { st.color = c; colorIn.value = c; if (st.tool === "erase") st.tool = "pen"; paintPal(); paintTools(); } })));
  colorIn.oninput = () => { st.color = colorIn.value; paintPal(); };
  const paintTools = () => tools.replaceChildren(...[["pen", "Pen"], ["erase", "Eraser"], ["fill", "Fill"], ["pick", "Picker"]]
    .map(([id, label]) => h("button", { class: "btn sm", "aria-pressed": String(st.tool === id), onclick: () => { st.tool = id; paintTools(); } }, label)));

  const undo = () => { const u = st.undo.pop(); if (u && st.frames[u.i]) { st.frames[u.i] = u.data; st.cur = u.i; paint(); } };
  const keys = (e) => { if ((e.metaKey || e.ctrlKey) && e.key === "z") { e.preventDefault(); undo(); } };
  document.addEventListener("keydown", keys);

  const payload = () => ({ frames: st.frames.map((f) => bytesToB64(f)), width: W, height: H });
  const importIn = h("input", { type: "file", accept: "image/*", class: "hidden", id: "drawImport" });
  importIn.onchange = async () => {
    const f = importIn.files[0]; if (!f) return;
    const r = await api("/api/process_image", { body: { data_b64: await fileToBase64(f), fit: "contain" } });
    pushUndo();
    st.frames[st.cur] = Uint8Array.from(atob(r.frame_b64), (c) => c.charCodeAt(0));
    paint(); importIn.value = "";
  };

  let playTimer = null;
  const previewBtn = h("button", { class: "btn sm" }, icon("i-play"), "Preview");
  previewBtn.onclick = () => {
    if (playTimer) { clearInterval(playTimer); playTimer = null; previewBtn.lastChild.textContent = "Preview"; return; }
    previewBtn.lastChild.textContent = "Stop";
    playTimer = setInterval(() => { st.cur = (st.cur + 1) % st.frames.length; paint(); }, st.delay);
  };
  speed.oninput = () => { st.delay = Number(speed.value); if (playTimer) { previewBtn.click(); previewBtn.click(); } };

  box.append(h("div", { class: "editor" },
    h("div", { class: "stack" },
      h("div", { class: "canvas-wrap" }, cvs),
      h("div", { class: "card", style: "padding:10px" },
        h("div", { class: "row" }, h("b", {}, "Frames"), h("span", { class: "spacer" }), previewBtn,
          h("button", { class: "btn sm", onclick: () => { st.frames.splice(st.cur + 1, 0, blank()); st.cur++; paint(); } }, "Blank frame"),
          h("button", { class: "btn sm danger", onclick: () => { if (st.frames.length > 1) { st.frames.splice(st.cur, 1); st.cur = Math.max(0, st.cur - 1); paint(); } } }, "Delete frame")),
        framesBar,
        h("label", { class: "field" }, "Frame delay (ms)", speed),
        h("label", { class: "row small" }, h("input", { type: "checkbox", checked: st.onion, onchange: (e) => { st.onion = e.target.checked; paint(); } }), "Show previous frame faintly (onion skin)"))),
    h("div", { class: "stack" },
      h("div", { class: "card", style: "padding:12px" }, h("div", { class: "stack" }, tools, pal, h("div", { class: "row" }, colorIn, h("span", { class: "muted small" }, "Custom colour")))),
      h("div", { class: "card", style: "padding:12px" }, h("div", { class: "stack" },
        h("div", { class: "row" },
          h("button", { class: "btn sm", onclick: undo }, "Undo"),
          h("button", { class: "btn sm", onclick: () => { pushUndo(); st.frames[st.cur] = blank(); paint(); } }, "Clear"),
          h("label", { class: "btn sm", for: "drawImport" }, "Import image", importIn)),
        h("button", { class: "btn primary", onclick: (e) => { if (needDisplay()) return; act(e.currentTarget, () => api("/api/upload_frames", { body: { ...payload(), speed: Math.max(1, Math.min(15, Math.round(st.delay / 60))) } }), "Sent to display"); } }, icon("i-send"), "Send to display"),
        h("label", { class: "field" }, "Name", nameIn),
        h("div", { class: "row" },
          h("button", { class: "btn", onclick: async (e) => { const r = await act(e.currentTarget, () => api("/api/library", { body: { ...payload(), name: nameIn.value || "Untitled", id: st.id } }), "Saved to Library"); if (r) st.id = r.item.id; } }, "Save"),
          h("button", { class: "btn", onclick: (e) => act(e.currentTarget, async () => {
            const r = await api("/api/export_gif", { body: { ...payload(), delay_ms: st.delay } });
            const a = h("a", { href: `data:image/gif;base64,${r.gif_b64}`, download: `${(nameIn.value || "loy-pixel").replace(/[^\w-]+/g, "_")}.gif` });
            document.body.append(a); a.click(); a.remove();
          }) }, icon("i-download"), "Export GIF")))))));

  paintPal(); paintTools(); paint();
  if (editId) {
    api("/api/library").then((d) => {
      const it = (d.items || []).find((x) => x.id === editId);
      if (!it || it.width !== W || it.height !== H) return;
      st.frames = it.frames.map((b) => Uint8Array.from(atob(b), (c) => c.charCodeAt(0)));
      st.id = it.id; st.name = it.name; nameIn.value = it.name; st.cur = 0; paint();
    });
  }
  return () => { document.removeEventListener("keydown", keys); if (playTimer) clearInterval(playTimer); };
}

// ======================================================================
// Text
// ======================================================================

function textMode(box) {
  const text = h("input", { type: "text", value: "HELLO ✨", maxlength: 200, "aria-label": "Text" });
  const color = h("input", { type: "color", value: "#ffd23f", "aria-label": "Text colour" });
  const bg = h("input", { type: "color", value: "#000000", "aria-label": "Background colour" });
  const size = h("select", { "aria-label": "Text size" }, ...[[12, "Small"], [16, "Medium"], [24, "Large"], [32, "Huge"]].map(([v, l]) => h("option", { value: v, selected: v === 16 }, l)));
  let scroll = "left";
  const speed = h("input", { type: "range", min: 1, max: 15, value: 9, "aria-label": "Scroll speed" });
  box.append(h("div", { class: "card stack" },
    h("label", { class: "field" }, "Text (emoji supported)", text),
    h("div", { class: "row" }, h("label", { class: "row small" }, color, "Text"), h("label", { class: "row small" }, bg, "Background"), h("div", { style: "width:160px" }, size)),
    h("div", {}, h("div", { class: "muted small", style: "margin-bottom:6px" }, "Motion"), seg([["left", "Scroll left"], ["right", "Scroll right"], ["up", "Scroll up"], ["static", "Still"]], scroll, (v) => { scroll = v; })),
    h("label", { class: "field" }, "Speed", speed),
    h("div", { class: "row" }, h("button", { class: "btn primary", onclick: (e) => {
      if (needDisplay()) return;
      act(e.currentTarget, () => api("/api/send_text", { body: { text: text.value, color: color.value, bg: bg.value, size: Number(size.value), scroll, speed: Number(speed.value) } }), "Text sent");
    } }, icon("i-send"), "Send text"))));
  box.append(notifyCard());
}

function notifyCard() {
  const title = h("input", { type: "text", value: "DONE", maxlength: 10, "aria-label": "Alert title" });
  const sub = h("input", { type: "text", value: "", maxlength: 10, "aria-label": "Alert subtitle" });
  let style = "success";
  const dur = h("input", { type: "number", min: 0, max: 600, value: 10, "aria-label": "Seconds on screen" });
  return h("div", { class: "card stack" },
    h("h2", {}, "Quick alert"),
    h("p", { class: "muted small" }, "Shows a short alert, then switches back to what was on the display. The same alert is available to scripts at POST /api/notify."),
    h("div", { class: "grid-2" }, h("label", { class: "field" }, "Title (10 characters)", title), h("label", { class: "field" }, "Subtitle", sub)),
    seg([["success", "Success"], ["info", "Info"], ["warning", "Warning"], ["error", "Error"]], style, (v) => { style = v; }),
    h("label", { class: "field", style: "max-width:200px" }, "Seconds on screen (0 = until next upload)", dur),
    h("div", {}, h("button", { class: "btn", onclick: (e) => { if (needDisplay()) return; act(e.currentTarget, () => api("/api/notify", { body: { title: title.value, subtitle: sub.value, style, duration_s: Number(dur.value) } }), "Alert shown"); } }, "Show alert")));
}

// ======================================================================
// Photo & video
// ======================================================================

function mediaMode(box) {
  const img = h("input", { type: "file", accept: "image/*", id: "imgIn" });
  const fit = h("select", { "aria-label": "Fit" }, h("option", { value: "cover" }, "Fill (crop)"), h("option", { value: "contain" }, "Fit (letterbox)"), h("option", { value: "stretch" }, "Stretch"));
  const bri = h("input", { type: "range", min: 0.3, max: 2, step: 0.05, value: 1, "aria-label": "Brightness" });
  const con = h("input", { type: "range", min: 0.3, max: 2, step: 0.05, value: 1.1, "aria-label": "Contrast" });
  const sat = h("input", { type: "range", min: 0, max: 2.5, step: 0.05, value: 1.2, "aria-label": "Saturation" });
  const dither = h("input", { type: "checkbox", "aria-label": "Dither" });
  const prev = h("div", { class: "led", style: "max-width:260px" }, h("div", { class: "empty" }, "Pick a photo"));
  let b64 = null;
  const params = () => ({ data_b64: b64, fit: fit.value, brightness: Number(bri.value), contrast: Number(con.value), saturation: Number(sat.value), dither: dither.checked });
  const refresh = async () => {
    if (!b64) return;
    const r = await api("/api/process_image", { body: params() }).catch(() => null);
    if (!r) return;
    const c = h("canvas", { width: W, height: H });
    const id = c.getContext("2d").createImageData(W, H); const raw = atob(r.frame_b64);
    for (let i = 0, j = 0; i < raw.length; i += 3, j += 4) { id.data[j] = raw.charCodeAt(i); id.data[j + 1] = raw.charCodeAt(i + 1); id.data[j + 2] = raw.charCodeAt(i + 2); id.data[j + 3] = 255; }
    c.getContext("2d").putImageData(id, 0, 0);
    prev.replaceChildren(c);
  };
  let t; const later = () => { clearTimeout(t); t = setTimeout(refresh, 200); };
  img.onchange = async () => { if (img.files[0]) { b64 = await fileToBase64(img.files[0]); refresh(); } };
  [fit, bri, con, sat, dither].forEach((x) => x.addEventListener("input", later));

  const vid = h("input", { type: "file", accept: "video/*,image/gif", id: "vidIn" });
  const start = h("input", { type: "number", min: 0, step: 0.5, value: 0, "aria-label": "Start second" });
  const dur = h("input", { type: "number", min: 1, max: 10, step: 0.5, value: 3, "aria-label": "Clip length" });
  const fps = h("input", { type: "number", min: 2, max: 15, value: 10, "aria-label": "Frames per second" });

  box.append(
    h("div", { class: "card" }, h("h2", {}, "Photo"),
      h("div", { class: "grid-2", style: "margin-top:12px" },
        h("div", { class: "stack" }, img, h("label", { class: "field" }, "Fit", fit), h("label", { class: "field" }, "Brightness", bri),
          h("label", { class: "field" }, "Contrast", con), h("label", { class: "field" }, "Saturation", sat), h("label", { class: "row small" }, dither, "Dither (smoother gradients)"),
          h("div", {}, h("button", { class: "btn primary", onclick: (e) => { if (!b64) { toast("Pick a photo first", "error"); return; } if (needDisplay()) return; act(e.currentTarget, () => api("/api/process_image", { body: { ...params(), send: true } }), "Photo sent"); } }, icon("i-send"), "Send photo"))),
        prev)),
    h("div", { class: "card" }, h("h2", {}, "Video clip → animation"),
      h("p", { class: "muted small" }, "Turns a few seconds of video into a looping 64×64 animation. Needs ffmpeg installed on this computer for most video formats."),
      h("div", { class: "stack" }, vid,
        h("div", { class: "grid-3" }, h("label", { class: "field" }, "Start (s)", start), h("label", { class: "field" }, "Length (s)", dur), h("label", { class: "field" }, "FPS", fps)),
        h("div", {}, h("button", { class: "btn primary", onclick: async (e) => {
          const f = vid.files[0]; if (!f) { toast("Pick a video first", "error"); return; }
          if (f.size > 30 * 1024 * 1024) { toast("Video is larger than 30 MB. Trim it first.", "error"); return; }
          if (needDisplay()) return;
          act(e.currentTarget, async () => api("/api/upload_video", { body: { data_b64: await fileToBase64(f), filename: f.name, start_s: Number(start.value), duration_s: Number(dur.value), fps: Number(fps.value), send: true } }), "Animation sent");
        } }, icon("i-send"), "Convert & send")))));
}

// ======================================================================
// Effects
// ======================================================================

function effectsMode(box) {
  const grid = h("div", { class: "tiles" });
  const c1 = h("input", { type: "color", value: "#05d9e8", "aria-label": "Colour 1" });
  const c2 = h("input", { type: "color", value: "#ff2a6d", "aria-label": "Colour 2" });
  const dens = h("input", { type: "range", min: 0.1, max: 1, step: 0.05, value: 0.6, "aria-label": "Density" });
  box.append(h("div", { class: "card" },
    h("div", { class: "row" }, h("label", { class: "row small" }, c1, "Colour 1"), h("label", { class: "row small" }, c2, "Colour 2"), h("label", { class: "field", style: "flex:1;min-width:160px" }, "Density", dens)),
    h("p", { class: "muted small" }, "Effects are generated on this computer, then sent as an animation.")), h("div", { style: "margin-top:16px" }, grid));
  api("/api/procedural").then((d) => {
    grid.replaceChildren(...d.effects.map((fx) => h("button", { class: "tile", onclick: (e) => {
      if (needDisplay()) return;
      act(e.currentTarget, () => api("/api/procedural", { body: { effect: fx.id, color1: c1.value, color2: c2.value, density: Number(dens.value), frames: 16, send: true } }), `${fx.name} sent`);
    } }, h("div", { class: "led" }, h("div", { class: "empty" }, "✨")), h("span", { class: "t-name" }, fx.name), h("span", { class: "t-sub" }, fx.category))));
  });
}

// ======================================================================
// QR
// ======================================================================

function qrMode(box) {
  const text = h("input", { type: "text", placeholder: "Wi-Fi details, a link, any text", maxlength: 1000, "aria-label": "QR content" });
  const fg = h("input", { type: "color", value: "#ffffff", "aria-label": "Foreground" });
  const bg = h("input", { type: "color", value: "#000000", "aria-label": "Background" });
  box.append(h("div", { class: "card stack" },
    h("label", { class: "field" }, "QR content", text),
    h("div", { class: "row" }, h("label", { class: "row small" }, fg, "Dots"), h("label", { class: "row small" }, bg, "Background")),
    h("p", { class: "muted small" }, "64×64 pixels fits about 50 characters reliably. Generated locally."),
    h("div", {}, h("button", { class: "btn primary", onclick: (e) => { if (needDisplay()) return; act(e.currentTarget, () => api("/api/qrcode", { body: { text: text.value, fg: fg.value, bg: bg.value, send: true } }), "QR code sent"); } }, icon("i-send"), "Send QR code"))));
}

// ======================================================================
// Games & timers (built into the display firmware)
// ======================================================================

function playMode(box) {
  const ctl = (body, msg) => (e) => { if (needDisplay()) return; act(e.currentTarget, () => api("/api/control", { body }), msg); };
  const game = h("select", { "aria-label": "Game" }, ...[[0, "Snake"], [1, "Blocks"], [2, "Breakout"], [3, "Arcade"]].map(([v, l]) => h("option", { value: v }, l)));
  const opt = (o, label, cls = "btn") => h("button", { class: cls, "aria-label": label, onclick: ctl({ action: "game_opt", opt: o }) }, ["up", "down", "left", "right"].includes(o) ? icon(`i-${o}`) : label);
  const keyMap = { ArrowUp: "up", ArrowDown: "down", ArrowLeft: "left", ArrowRight: "right", Enter: "start", " ": "pause" };
  const onKey = (e) => {
    const o = keyMap[e.key];
    if (!o || !connected() || /INPUT|SELECT|TEXTAREA/.test(document.activeElement?.tagName || "")) return;
    e.preventDefault();
    api("/api/control", { body: { action: "game_opt", opt: o }, quiet: true });
  };
  document.addEventListener("keydown", onKey);
  const hh = h("input", { type: "number", min: 0, max: 99, value: 0, "aria-label": "Hours" });
  const mm = h("input", { type: "number", min: 0, max: 59, value: 5, "aria-label": "Minutes" });
  const ss = h("input", { type: "number", min: 0, max: 59, value: 0, "aria-label": "Seconds" });
  const red = h("input", { type: "number", min: 0, max: 999, value: 0, "aria-label": "Red score" });
  const blue = h("input", { type: "number", min: 0, max: 999, value: 0, "aria-label": "Blue score" });
  box.append(h("div", { class: "grid-2" },
    h("div", { class: "card stack" }, h("h2", {}, "Built-in games"),
      h("p", { class: "muted small" }, "These games run on the display itself. Use the buttons or your arrow keys. (Evidence: from the vendor app; game names may differ by firmware.)"),
      h("div", { class: "row" }, h("div", { style: "flex:1" }, game), h("button", { class: "btn primary", onclick: (e) => ctl({ action: "game_launch", game_id: Number(game.value) }, "Game started")(e) }, icon("i-play"), "Start")),
      h("div", { class: "dpad" }, h("span"), opt("up", "Up"), h("span"), opt("left", "Left"), opt("start", "OK", "btn primary"), opt("right", "Right"), h("span"), opt("down", "Down"), h("span")),
      h("div", { class: "row", style: "justify-content:center" }, opt("pause", "Pause", "btn sm"), opt("exit", "Exit game", "btn sm danger"))),
    h("div", { class: "stack" },
      h("div", { class: "card stack" }, h("h2", {}, "Countdown"),
        h("div", { class: "grid-3" }, h("label", { class: "field" }, "Hours", hh), h("label", { class: "field" }, "Minutes", mm), h("label", { class: "field" }, "Seconds", ss)),
        h("div", { class: "row" }, h("button", { class: "btn primary", onclick: (e) => ctl({ action: "countdown", hours: Number(hh.value), minutes: Number(mm.value), seconds: Number(ss.value) }, "Countdown started")(e) }, "Start countdown"),
          h("button", { class: "btn", onclick: ctl({ action: "stopwatch", fmt: 0 }, "Stopwatch started") }, "Stopwatch"))),
      h("div", { class: "card stack" }, h("h2", {}, "Scoreboard"),
        h("div", { class: "grid-2" }, h("label", { class: "field" }, "Red", red), h("label", { class: "field" }, "Blue", blue)),
        h("div", {}, h("button", { class: "btn", onclick: (e) => ctl({ action: "scoreboard", red: Number(red.value), blue: Number(blue.value) }, "Scoreboard updated")(e) }, "Show scores"))))));
  return () => document.removeEventListener("keydown", onKey);
}
