// Shared helpers: API client, live status store, DOM builder, toasts, dialogs.

export const store = {
  status: null,
  settings: null,
  listeners: new Set(),
  set(patch) {
    Object.assign(this, patch);
    for (const fn of this.listeners) fn(this);
  },
  on(fn) { this.listeners.add(fn); return () => this.listeners.delete(fn); },
};

export class ApiError extends Error {
  constructor(message, status, data) { super(message); this.status = status; this.data = data; }
}

export async function api(path, { method, body, quiet } = {}) {
  const opts = { method: method || (body !== undefined ? "POST" : "GET"), headers: {} };
  if (body !== undefined) {
    opts.headers["Content-Type"] = "application/json";
    opts.body = JSON.stringify(body);
  }
  let resp;
  try {
    resp = await fetch(path, opts);
  } catch (e) {
    const err = new ApiError("LOY Pixel server is not reachable", 0);
    if (!quiet) toast(err.message, "error");
    throw err;
  }
  if (resp.status === 401 && !path.startsWith("/api/auth")) {
    window.dispatchEvent(new CustomEvent("loy:auth-required"));
    throw new ApiError("Login required", 401);
  }
  const type = resp.headers.get("Content-Type") || "";
  const data = type.includes("json") ? await resp.json() : await resp.text();
  if (!resp.ok || (data && typeof data === "object" && data.error && data.ok !== true)) {
    const msg = (data && data.error) || `Request failed (${resp.status})`;
    if (!quiet) toast(msg, "error");
    throw new ApiError(msg, resp.status, data);
  }
  return data;
}

/** Tiny DOM builder: h("div", {class:"x", onclick}, child, "text"). Text is never parsed as HTML. */
export function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false) continue;
    if (k === "class") el.className = v;
    else if (k === "style") el.style.cssText = v;
    else if (k === "value") el.value = v;
    else if (k === "checked") el.checked = !!v;
    else if (k === "disabled") el.disabled = !!v;
    else if (k.startsWith("on") && typeof v === "function") el.addEventListener(k.slice(2), v);
    else el.setAttribute(k, v === true ? "" : String(v));
  }
  for (const kid of kids.flat(Infinity)) {
    if (kid == null || kid === false) continue;
    el.append(kid instanceof Node ? kid : String(kid));
  }
  return el;
}

export function icon(id) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("class", "ico");
  svg.setAttribute("aria-hidden", "true");
  const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
  use.setAttribute("href", `#${id}`);
  svg.append(use);
  return svg;
}

export function toast(msg, kind = "info", ms = 4200) {
  const box = document.getElementById("toasts");
  const el = h("div", { class: `toast ${kind}`, role: kind === "error" ? "alert" : "status" }, msg);
  box.append(el);
  setTimeout(() => el.remove(), ms);
}

/** Run an async action with a busy button and a success toast. */
export async function act(btn, fn, okMsg) {
  if (btn) btn.disabled = true;
  try {
    const res = await fn();
    if (okMsg) toast(okMsg, "ok");
    return res;
  } catch (e) {
    return null;
  } finally {
    if (btn) btn.disabled = false;
  }
}

export function confirmDialog({ title, body, ok = "Continue", danger = false }) {
  return new Promise((resolve) => {
    const dlg = h("dialog", { "aria-labelledby": "dlgTitle" },
      h("h2", { id: "dlgTitle" }, title),
      typeof body === "string" ? h("p", { class: "muted" }, body) : body,
      h("div", { class: "row end", style: "margin-top:16px" },
        h("button", { class: "btn", onclick: () => { dlg.close(); resolve(false); } }, "Cancel"),
        h("button", { class: `btn ${danger ? "danger" : "primary"}`, onclick: () => { dlg.close(); resolve(true); } }, ok)));
    dlg.addEventListener("close", () => { dlg.remove(); resolve(false); });
    document.body.append(dlg);
    dlg.showModal();
  });
}

export function connected() { return !!(store.status && store.status.connected); }

/** A small LED-style preview. `src` may be empty. */
export function ledPreview(src, { alt = "", mini = false } = {}) {
  const box = h("div", { class: `led${mini ? " mini" : ""}` });
  if (src) box.append(h("img", { src, alt, loading: "lazy" }));
  else box.append(h("div", { class: "empty" }, "Nothing playing"));
  return box;
}

export function viewHead(title, sub, ...actions) {
  return h("div", { class: "view-head" },
    h("div", {}, h("h1", {}, title), sub ? h("p", {}, sub) : null),
    actions.length ? h("div", { class: "row" }, ...actions) : null);
}

export function requireConnected(container) {
  if (connected()) return false;
  container.append(h("div", { class: "callout info" },
    "Connect a display first (or start the simulator) from ",
    h("a", { href: "#/displays" }, "Displays"), "."));
  return true;
}

export function fileToBase64(file) {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).split(",")[1] || "");
    r.onerror = reject;
    r.readAsDataURL(file);
  });
}

export function bytesToB64(bytes) {
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(s);
}

export function seg(options, value, onChange) {
  const wrap = h("div", { class: "seg", role: "group" });
  const render = (v) => {
    wrap.replaceChildren(...options.map(([val, label]) => h("button", {
      type: "button", "aria-pressed": String(val === v),
      onclick: () => { render(val); onChange(val); },
    }, label)));
  };
  render(value);
  return wrap;
}
