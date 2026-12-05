// Settings, remote access, privacy, help and About.
import { api, h, icon, store, toast, viewHead, act, confirmDialog } from "../core.js";

export async function render(el) {
  const local = await api("/api/auth/status", { quiet: true }).then((a) => a.is_local).catch(() => true);
  el.append(viewHead("Settings", "Appearance, remote access, privacy and help."),
    h("div", { class: "card mobile-only" }, h("div", { class: "row" },
      h("a", { class: "btn", href: "#/displays" }, "Displays"), h("a", { class: "btn", href: "#/schedule" }, "Schedule"), h("a", { class: "btn", href: "#/developer" }, "Developer"))),
    appearance(),
    remote(local),
    updates(local),
    privacy(),
    help(),
    about(),
    loyStudio());
}

const saveSetting = async (patch) => { const r = await api("/api/settings", { body: patch }); store.set({ settings: r.settings }); return r.settings; };

function sw(title, desc, checked, onchange, disabled = false) {
  return h("label", { class: "switch" }, h("span", { class: "label" }, h("b", {}, title), h("span", {}, desc)),
    h("input", { type: "checkbox", checked, disabled, onchange: (e) => onchange(e.target.checked) }));
}

function appearance() {
  const s = store.settings || {};
  const theme = h("select", { "aria-label": "Theme", onchange: async (e) => { await saveSetting({ theme: e.target.value }); } },
    ...[["dark", "Dark"], ["light", "Light"], ["system", "Match system"]].map(([v, l]) => h("option", { value: v, selected: s.theme === v }, l)));
  return h("div", { class: "card" }, h("div", { class: "card-head" }, h("h2", {}, "Appearance")),
    h("label", { class: "field", style: "max-width:260px" }, "Theme", theme),
    h("div", { class: "row", style: "margin-top:12px" }, h("button", { class: "btn sm", onclick: async () => { await saveSetting({ onboarding_done: false }); location.hash = ""; location.reload(); } }, "Show the welcome screen again")));
}

function remote(local) {
  const box = h("div", { class: "card" });
  const s = store.settings || {};
  box.append(h("div", { class: "card-head" }, h("h2", {}, "Use from your phone (same Wi-Fi)")));
  box.append(h("div", { class: "callout warn small", role: "note" },
    "Wi-Fi access uses plain, unencrypted HTTP. Turn it on only on a home network you trust, protect it with a password, and never expose LOY Pixel to the internet (no port forwarding)."));
  if (!local) { box.append(h("p", { class: "muted" }, "Remote access is managed on the computer running LOY Pixel.")); return box; }
  box.append(
    sw("Allow devices on my Wi-Fi", "Takes effect the next time LOY Pixel starts.", !!s.lan_enabled, async (v) => {
      await saveSetting({ lan_enabled: v });
      toast("Saved. Restart LOY Pixel to apply.", "ok");
    }));
  const pwd = h("input", { type: "password", autocomplete: "new-password", minlength: 8, placeholder: "At least 8 characters", "aria-label": "New password" });
  const details = h("div", { class: "stack", style: "margin-top:12px" });
  box.append(h("div", { class: "row", style: "margin-top:12px" }, h("div", { style: "flex:1;min-width:200px" }, pwd),
    h("button", { class: "btn", onclick: (e) => act(e.currentTarget, async () => { await api("/api/auth/set_password", { body: { password: pwd.value } }); pwd.value = ""; paint(); }, "Password saved. Phones need to log in again.") }, "Set password")), details);
  const paint = async () => {
    const info = await api("/api/phone_connect", { quiet: true }).catch(() => null);
    if (!info) return;
    details.replaceChildren(
      info.lan_enabled
        ? h("div", { class: "row" }, h("img", { src: `data:image/png;base64,${info.qr_png_b64}`, alt: `QR code for ${info.url}`, width: 140, height: 140, style: "border-radius:10px;background:#fff;padding:6px" }),
            h("div", { class: "stack" }, h("div", {}, "Open on your phone:"), h("code", {}, info.url), info.password_set ? null : h("div", { class: "callout warn small" }, "Set a password first: phones cannot log in without one.")))
        : h("p", { class: "muted small" }, "Remote access is off right now."));
    const sess = await api("/api/auth/sessions", { quiet: true }).catch(() => null);
    if (sess && sess.sessions && sess.sessions.length) {
      details.append(h("h3", {}, "Signed-in devices"), h("div", { class: "list" }, sess.sessions.map((x) => h("div", { class: "list-item" },
        h("div", { class: "grow" }, h("div", { class: "title" }, x.device || "Device"), h("div", { class: "sub" }, `Last seen ${x.last_seen || x.created || ""}`)),
        h("button", { class: "btn sm danger", onclick: async () => { await api("/api/auth/sessions", { body: { id: x.id } }); paint(); } }, "Sign out")))));
    }
  };
  paint();
  return box;
}

function updates(local) {
  const s = store.settings || {};
  const out = h("div", { class: "stack small", style: "margin-top:10px" });
  const box = h("div", { class: "card" }, h("div", { class: "card-head" }, h("h2", {}, "Updates")),
    h("p", { class: "muted small" }, `You have LOY Pixel ${store.version || ""}. Updates are never installed without your click, and only after their signature checks out.`));
  if (!local) { box.append(h("p", { class: "muted small" }, "Updates are managed on the computer running LOY Pixel.")); return box; }
  const install = async (e, r) => {
    if (!(await confirmDialog({ title: `Install LOY Pixel ${r.latest}?`, body: "LOY Pixel downloads the update, checks its signature, disconnects your display safely, then restarts as the new version. This takes about a minute.", ok: "Install and restart" }))) return;
    e.currentTarget.disabled = true;
    out.replaceChildren(h("div", {}, "Downloading and verifying…"));
    try {
      await api("/api/update/install", { body: {} });
      out.replaceChildren(h("div", {}, `Installing ${r.latest}. LOY Pixel will close and open again in a few seconds.`));
    } catch (err) {
      e.currentTarget.disabled = false;
      out.replaceChildren(h("div", { class: "callout warn small" }, (err.data && err.data.error) || err.message || "Update failed"), h("a", { href: r.release_url, target: "_blank", rel: "noopener" }, "Download it from the release page instead"));
    }
  };
  const show = (r) => {
    if (r.error) { out.replaceChildren(`Could not check: ${r.error}`); return; }
    if (!r.update_available) { out.replaceChildren("You are up to date."); return; }
    out.replaceChildren(
      h("div", {}, h("b", {}, `LOY Pixel ${r.latest} is available.`), " ", h("a", { href: r.release_url, target: "_blank", rel: "noopener" }, "What's new")),
      r.can_install
        ? h("div", { class: "row" }, h("button", { class: "btn primary sm", onclick: (e) => install(e, r) }, "Install update"))
        : h("div", { class: "muted" }, r.install_note || "", " ", h("a", { href: r.release_url, target: "_blank", rel: "noopener" }, "Open the release page")));
  };
  box.append(sw("Check for new releases", "Asks api.github.com once at start-up. Off by default. Nothing is installed without your click.", !!s.update_check, (v) => saveSetting({ update_check: v })),
    h("div", { class: "row", style: "margin-top:10px" }, h("button", { class: "btn sm", onclick: async (e) => {
      e.currentTarget.disabled = true;
      const r = await api("/api/update/check", { quiet: true }).catch((err) => err.data || { error: err.message });
      e.currentTarget.disabled = false;
      show(r);
    } }, "Check now")), out);
  return box;
}

function privacy() {
  return h("div", { class: "card" }, h("div", { class: "card-head" }, h("h2", {}, "Privacy")),
    h("ul", { class: "muted small", style: "margin:0;padding-left:18px" },
      h("li", {}, "No account, no analytics, no telemetry, no ads."),
      h("li", {}, "Everything runs on this computer and talks to the display over Bluetooth."),
      h("li", {}, "Internet is used only when you ask for it: Weather clock (city name to open-meteo.com), Library web search (search words to Wikimedia Commons), and the optional update check (api.github.com, plus the download from GitHub when you install an update)."),
      h("li", {}, "Your settings, artwork and schedule are stored in your user data folder, never inside the app.")));
}

function help() {
  const q = (title, ...body) => h("details", { style: "padding:8px 0;border-bottom:1px solid var(--border)" }, h("summary", { style: "cursor:pointer;font-weight:600" }, title), h("div", { class: "muted small", style: "margin-top:6px" }, ...body));
  return h("div", { class: "card" }, h("div", { class: "card-head" }, h("h2", {}, "Help")),
    q("My display does not show up in the scan", "Make sure it has USB power. Close the LOY phone app: the display accepts one Bluetooth connection at a time. On macOS, allow Bluetooth for LOY Pixel in System Settings → Privacy & Security → Bluetooth. Still missing? Unplug the display's USB for 3 seconds and scan again."),
    q("It shows the factory logo or switching gets stuck", "Use Displays → Repair display. It formats the display's program memory and puts back what was showing."),
    q("Uploads are slow", "LOY Pixel sends one packet at a time and waits for the display to confirm it (stop-and-wait). Faster modes are known to freeze this display until it is power-cycled, so LOY Pixel does not use them. A typical GIF takes 2–10 seconds."),
    q("Does it work with my display?", "See Developer → Compatibility. Only firmware listed as verified has been tested by LOY Pixel maintainers."),
    q("Where is my data?", "macOS: ~/Library/Application Support/LOY Pixel. Windows: %APPDATA%\\LOY Pixel. Linux: ~/.local/share/loy-pixel."));
}

function about() {
  return h("div", { class: "card" }, h("div", { class: "card-head" }, h("h2", {}, "About LOY Pixel")),
    h("p", {}, "Your pixels. Your rules. LOY Pixel is a free, open-source app for 64×64 LOY Bluetooth LED pixel displays."),
    h("p", { class: "muted small" }, "LOY Pixel is an independent project. It is not affiliated with, endorsed by, or supported by the display's manufacturer. Product names belong to their owners."),
    h("div", { class: "row" },
      h("a", { class: "btn sm", href: "https://github.com/WahdanZ/loy-pixel", target: "_blank", rel: "noopener" }, "Source code"),
      h("a", { class: "btn sm", href: "https://github.com/WahdanZ/loy-pixel/issues", target: "_blank", rel: "noopener" }, "Report a problem"),
      h("a", { class: "btn sm", href: "https://github.com/WahdanZ/loy-pixel/blob/main/LICENSE", target: "_blank", rel: "noopener" }, "MIT License")));
}

function loyStudio() {
  return h("div", { class: "card promo" },
    h("h2", {}, "Ready for a smarter desk?"),
    h("p", {}, "LOY Pixel gives you complete control over your LED display."),
    h("p", { class: "muted" }, "LOY Studio takes the experience further by connecting your computer, phones, displays, automations, and workspace into one intelligent, local-first desk ecosystem."),
    h("a", { class: "btn", href: "https://github.com/WahdanZ/loy-studio", target: "_blank", rel: "noopener" }, "Discover LOY Studio"));
}
