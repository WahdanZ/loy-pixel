import { api, h, icon, store, toast, connected, viewHead, act, fileToBase64, confirmDialog } from "../core.js";

let tab = "gifs";

export async function render(el) {
  const body = h("div");
  const tabs = h("div", { class: "seg", role: "tablist" });
  const setTab = (t) => { tab = t; drawTabs(); draw(); };
  const drawTabs = () => tabs.replaceChildren(...[["gifs", "GIF pack"], ["art", "My artwork"], ["web", "Web search"]]
    .map(([id, label]) => h("button", { type: "button", role: "tab", "aria-pressed": String(tab === id), onclick: () => setTab(id) }, label)));
  const draw = () => { body.replaceChildren(); ({ gifs: gifPack, art: artwork, web: webSearch })[tab](body); };
  el.append(viewHead("Library", "Everything you can send with one tap.", uploadButton()), tabs, h("div", { style: "margin-top:16px" }, body));
  drawTabs();
  draw();
}

function uploadButton() {
  const input = h("input", { type: "file", accept: "image/gif,image/png,image/jpeg,image/bmp,image/webp", class: "hidden", id: "libUpload" });
  input.onchange = async () => {
    const f = input.files[0];
    if (!f) return;
    if (!connected()) { toast("Connect a display first", "error"); return; }
    const b64 = await fileToBase64(f);
    await act(null, () => api("/api/upload_media", { body: { data_b64: b64, passthrough_gif: f.type === "image/gif" } }), `Sent ${f.name}`);
    input.value = "";
  };
  return h("label", { class: "btn primary", for: "libUpload" }, icon("i-upload"), "Send a file", input);
}

async function sendGif(file, label) {
  if (!connected()) { toast("Connect a display first", "error"); return; }
  await act(null, () => api("/api/gif_pack/send", { body: { file } }), `Sent ${label}`);
}

function isFav(file) { return ((store.settings && store.settings.favorites) || []).some((f) => f.target === file); }

async function toggleFav(g) {
  const favs = ((store.settings && store.settings.favorites) || []).filter((f) => f.target !== g.file);
  if (!isFav(g.file)) favs.unshift({ kind: "gif", target: g.file, label: g.label });
  const r = await api("/api/settings", { body: { favorites: favs } });
  store.set({ settings: r.settings });
}

let activeCat = "all";

async function gifPack(box) {
  box.append(h("p", { class: "muted" }, "Loading…"));
  const data = await api("/api/gif_pack");
  const chips = h("div", { class: "chips" });
  const grid = h("div", { class: "tiles" });
  const cats = [{ id: "all", label: "All" }, { id: "fav", label: "★ Favorites" }, ...data.categories];
  if (data.gifs.some((g) => g.user)) cats.push({ id: "mine", label: "Saved from web" });
  const paint = () => {
    chips.replaceChildren(...cats.map((c) => h("button", { class: "chip", "aria-pressed": String(activeCat === c.id), onclick: () => { activeCat = c.id; paint(); } }, c.label)));
    const list = data.gifs.filter((g) => activeCat === "all" || (activeCat === "fav" ? isFav(g.file) : g.category === activeCat));
    grid.replaceChildren(...(list.length ? list.map((g) => gifTile(g, paint)) : [h("p", { class: "muted" }, "Nothing here yet.")]));
  };
  box.replaceChildren(chips, grid);
  paint();
}

function gifTile(g, repaint) {
  const active = store.status && store.status.now_playing && store.status.now_playing.active_pin === `gif:${g.file}`;
  return h("div", { class: `tile${active ? " active" : ""}`, role: "button", tabindex: 0, title: g.blurb || g.label,
    onclick: () => sendGif(g.file, g.label),
    onkeydown: (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); sendGif(g.file, g.label); } } },
    h("button", { class: "fav", "aria-label": `Favorite ${g.label}`, "aria-pressed": String(isFav(g.file)),
      onclick: async (e) => { e.stopPropagation(); await toggleFav(g); repaint(); } }, "★"),
    h("div", { class: "led" }, h("img", { src: g.url, alt: "", loading: "lazy" })),
    h("span", { class: "t-name" }, g.emoji ? h("span", { class: "t-emoji", "aria-hidden": "true" }, g.emoji) : null, g.label),
    h("span", { class: "t-sub" }, g.blurb || ""));
}

// ---------- saved pixel art ----------

function framesToCanvas(b64, w, hgt) {
  const c = h("canvas", { width: w, height: hgt });
  const ctx = c.getContext("2d");
  const raw = atob(b64);
  const img = ctx.createImageData(w, hgt);
  for (let i = 0, j = 0; i < raw.length; i += 3, j += 4) {
    img.data[j] = raw.charCodeAt(i); img.data[j + 1] = raw.charCodeAt(i + 1); img.data[j + 2] = raw.charCodeAt(i + 2); img.data[j + 3] = 255;
  }
  ctx.putImageData(img, 0, 0);
  return c;
}

async function artwork(box) {
  const data = await api("/api/library");
  const items = data.items || [];
  if (!items.length) {
    box.append(h("div", { class: "empty-state" }, h("h2", {}, "No saved artwork yet"),
      h("p", {}, "Draw something in the Studio and press Save."), h("a", { class: "btn primary", href: "#/studio" }, "Open Studio")));
    return;
  }
  const grid = h("div", { class: "tiles" });
  for (const it of items) {
    grid.append(h("div", { class: "tile" },
      h("div", { class: "led" }, framesToCanvas(it.frames[0], it.width, it.height)),
      h("span", { class: "t-name" }, it.name),
      h("span", { class: "t-sub" }, `${it.frames.length} frame${it.frames.length > 1 ? "s" : ""}`),
      h("div", { class: "row" },
        h("button", { class: "btn sm primary", onclick: (e) => {
          if (!connected()) { toast("Connect a display first", "error"); return; }
          act(e.currentTarget, () => api("/api/upload_frames", { body: { frames: it.frames, width: it.width, height: it.height } }), `Sent ${it.name}`);
        } }, "Send"),
        h("a", { class: "btn sm", href: `#/studio/${encodeURIComponent(it.id)}` }, "Edit"),
        h("button", { class: "btn sm danger", "aria-label": `Delete ${it.name}`, onclick: async () => {
          if (!(await confirmDialog({ title: `Delete “${it.name}”?`, body: "This removes it from your library on this computer.", ok: "Delete", danger: true }))) return;
          await api(`/api/library/${encodeURIComponent(it.id)}`, { method: "DELETE" });
          box.replaceChildren(); artwork(box);
        } }, icon("i-trash")))));
  }
  box.append(grid);
}

// ---------- web search (opt-in network use) ----------

async function webSearch(box) {
  const q = h("input", { type: "search", placeholder: "Search Wikimedia Commons for GIFs (e.g. cat, rocket)", "aria-label": "Search GIFs" });
  const results = h("div", { class: "tiles", style: "margin-top:14px" });
  const go = async (e) => {
    e.preventDefault();
    if (!q.value.trim()) return;
    results.replaceChildren(h("p", { class: "muted" }, "Searching…"));
    const r = await api(`/api/gif_search?q=${encodeURIComponent(q.value.trim())}&limit=18`).catch(() => ({ results: [] }));
    const list = r.results || r.gifs || [];
    results.replaceChildren(...(list.length ? list.map(webTile) : [h("p", { class: "muted" }, "No GIFs found.")]));
  };
  box.append(
    h("div", { class: "callout info" }, "Web search is the only part of the Library that uses the internet: your search words go to Wikimedia Commons. Check each GIF's license before sharing it."),
    h("form", { class: "row", style: "margin-top:12px", onsubmit: go }, h("div", { style: "flex:1" }, q), h("button", { class: "btn primary", type: "submit" }, "Search")),
    results);
}

function webTile(g) {
  const url = g.url || g.gif_url;
  const preview = g.preview || g.preview_url || url;
  return h("div", { class: "tile" },
    h("div", { class: "led" }, h("img", { src: preview, alt: g.title || "", loading: "lazy", referrerpolicy: "no-referrer" })),
    h("span", { class: "t-name" }, g.title || "GIF"),
    h("div", { class: "row" },
      h("button", { class: "btn sm primary", onclick: (e) => {
        if (!connected()) { toast("Connect a display first", "error"); return; }
        act(e.currentTarget, () => api("/api/gif_fetch_send", { body: { url, send: true } }), "Sent");
      } }, "Send"),
      h("button", { class: "btn sm", onclick: (e) => act(e.currentTarget, () => api("/api/gif_fetch_send", { body: { url, send: false, save_name: (g.title || "web").slice(0, 30) } }), "Saved to your GIF pack") }, "Save")));
}
