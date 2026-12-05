// LOY Pixel website: hero LED panel demo. Works without this script (shows the first GIF).
// Cycles through built-in GIFs, lets visitors pick one, and has a Pause button.
// With prefers-reduced-motion, it shows still frames and never auto-advances.
(() => {
  const img = document.getElementById("panel-img");
  const still = document.getElementById("panel-still");
  const nameEl = document.getElementById("panel-name");
  const pauseBtn = document.getElementById("panel-pause");
  const buttons = Array.from(document.querySelectorAll("#panel-thumbs button"));
  if (!img || !buttons.length) return;

  const reduce = window.matchMedia("(prefers-reduced-motion: reduce)");
  const ROTATE_MS = 6000;
  let index = 0;
  let paused = reduce.matches;
  let timer = null;

  const show = (i, fade) => {
    index = (i + buttons.length) % buttons.length;
    const b = buttons[index];
    const base = `assets/gifs/${b.dataset.gif}`;
    const apply = () => {
      const file = paused ? `${base}.png` : `${base}.gif`;
      if (still) still.srcset = file; // the <source> wins under reduced motion, so keep it in step
      img.src = file;
      img.alt = `Pixel art on a 64×64 LED panel: ${b.dataset.name}, ${b.dataset.alt}`;
      nameEl.textContent = b.dataset.name;
      buttons.forEach((x, j) => x.setAttribute("aria-pressed", String(j === index)));
      img.classList.remove("fade");
    };
    if (fade && !reduce.matches) {
      img.classList.add("fade");
      setTimeout(apply, 250);
    } else {
      apply();
    }
  };

  const schedule = () => {
    clearInterval(timer);
    timer = paused ? null : setInterval(() => show(index + 1, true), ROTATE_MS);
  };

  const setPaused = (value) => {
    paused = value;
    pauseBtn.textContent = paused ? "Play" : "Pause";
    pauseBtn.setAttribute("aria-pressed", String(paused));
    pauseBtn.setAttribute("aria-label", paused ? "Play the animation" : "Pause the animation");
    show(index, false);
    schedule();
  };

  buttons.forEach((b, i) => b.addEventListener("click", () => { show(i, false); schedule(); }));
  pauseBtn.hidden = false;
  pauseBtn.addEventListener("click", () => setPaused(!paused));
  reduce.addEventListener?.("change", (e) => setPaused(e.matches));

  // Preload the GIFs once the page is idle so switching is instant.
  window.addEventListener("load", () => {
    buttons.forEach((b) => { const p = new Image(); p.src = `assets/gifs/${b.dataset.gif}.gif`; });
  });

  setPaused(paused);
})();
