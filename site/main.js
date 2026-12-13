(() => {
  const root = document.documentElement;
  const system = matchMedia("(prefers-color-scheme: dark)");
  const toggle = document.querySelector(".theme-toggle");
  const themeColor = document.querySelector('meta[name="theme-color"]');
  const stored = () => { try { return localStorage.getItem("theme"); } catch (e) { return null; } };
  const store = value => { try { value ? localStorage.setItem("theme", value) : localStorage.removeItem("theme"); } catch (e) {} };
  const apply = theme => {
    root.dataset.theme = theme;
    const next = theme === "dark" ? "light" : "dark";
    toggle.setAttribute("aria-label", `Switch to ${next} theme`);
    toggle.title = `Switch to ${next} theme`;
    themeColor.content = theme === "dark" ? "#0b0c0e" : "#faf6f0";
  };
  apply(root.dataset.theme || (system.matches ? "dark" : "light"));
  const still = () => matchMedia("(prefers-reduced-motion: reduce)").matches;
  const swap = theme => {
    if (still()) return apply(theme);
    if (!document.startViewTransition) {
      root.classList.add("theme-fading");
      apply(theme);
      setTimeout(() => root.classList.remove("theme-fading"), 500);
      return;
    }
    const box = toggle.getBoundingClientRect();
    const x = box.left + box.width / 2;
    const y = box.top + box.height / 2;
    const r = Math.hypot(Math.max(x, innerWidth - x), Math.max(y, innerHeight - y));
    document.startViewTransition(() => apply(theme)).ready.then(() => {
      root.animate(
        { clipPath: [`circle(0px at ${x}px ${y}px)`, `circle(${r}px at ${x}px ${y}px)`] },
        { duration: 700, easing: "cubic-bezier(0.65, 0, 0.35, 1)", pseudoElement: "::view-transition-new(root)" }
      );
    });
  };
  const warm = () => document.querySelectorAll(".device__screen img").forEach(img => { img.loading = "eager"; });
  ["pointerenter", "pointerdown", "focus"].forEach(type => toggle.addEventListener(type, warm, { once: true, passive: true }));
  toggle.addEventListener("click", () => {
    warm();
    const next = root.dataset.theme === "dark" ? "light" : "dark";
    store(next === (system.matches ? "dark" : "light") ? null : next);
    swap(next);
  });
  system.addEventListener("change", e => { if (!stored()) swap(e.matches ? "dark" : "light"); });
})();

(() => {
  const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
  const narrow = innerWidth < 640;

  const fill = (host, count) => {
    for (let i = 0; i < count; i++) {
      const s = document.createElement("span");
      s.className = "strand";
      s.style.left = ((i + Math.random() * 0.8) / count * 100).toFixed(2) + "%";
      s.style.opacity = (0.15 + Math.random() * 0.4).toFixed(2);
      s.style.setProperty("--sway", (8 + Math.random() * 6).toFixed(1) + "s");
      s.style.setProperty("--fall", (6 + Math.random() * 8).toFixed(1) + "s");
      s.style.setProperty("--fall-delay", (-Math.random() * 12).toFixed(1) + "s");
      host.appendChild(s);
    }
  };
  document.querySelectorAll(".strands").forEach((host, i) => fill(host, (narrow ? 16 : 40) >> i));

  const diagram = document.querySelector(".diagram");
  if ("IntersectionObserver" in window) {
    const io = new IntersectionObserver(entries => {
      if (entries.some(e => e.isIntersecting)) { diagram.classList.add("on"); io.disconnect(); }
    }, { threshold: 0.2 });
    io.observe(diagram);
  } else {
    diagram.classList.add("on");
  }

  if (still) return;
  const puppet = document.getElementById("puppet");
  const strands = document.querySelector(".hero .strands");
  let mx = 0, my = 0, cx = 0, cy = 0, sy = scrollY;
  addEventListener("pointermove", e => {
    mx = e.clientX / innerWidth - 0.5;
    my = e.clientY / innerHeight - 0.5;
  }, { passive: true });
  const stacked = matchMedia("(max-width: 960px)");
  const tick = t => {
    cx += (mx - cx) * 0.05;
    cy += (my - cy) * 0.05;
    sy += (scrollY - sy) * 0.12;
    if (sy < innerHeight * 1.2) {
      const s = t / 1000;
      puppet.style.transform =
        `translate3d(${cx * -16}px, ${(stacked.matches ? 0 : sy * 0.22) + cy * -10 + Math.sin(s * 0.8) * 6}px, 0) ` +
        `rotateX(${10 + cy * -4}deg) rotateY(${-24 + cx * 7}deg) rotateZ(${7 + Math.sin(s * 0.6) * 0.8}deg)`;
      strands.style.transform = `translate3d(${cx * 8}px, ${sy * 0.08}px, 0)`;
    }
    requestAnimationFrame(tick);
  };
  requestAnimationFrame(tick);
})();

(() => {
  const fields = document.querySelectorAll("[data-release]");
  if (!fields.length) return;
  const KEY = "release";
  const MAX_AGE = 6 * 3600 * 1000;
  const show = release => fields.forEach(el => {
    const value = release[el.dataset.release];
    if (value) el.textContent = value;
  });
  let cached = null;
  try { cached = JSON.parse(localStorage.getItem(KEY)); } catch (e) {}
  if (cached) show(cached);
  if (cached && Date.now() - cached.at < MAX_AGE) return;
  fetch("https://api.github.com/repos/zlotny/marionette/releases/latest", { headers: { Accept: "application/vnd.github+json" } })
    .then(r => r.ok ? r.json() : Promise.reject(r.status))
    .then(data => {
      const version = String(data.tag_name || "").replace(/^v/, "");
      if (!/^\d+\.\d+\.\d+$/.test(version)) return;
      const apk = (data.assets || []).find(a => a.name === "marionette.apk");
      const release = {
        version,
        short: version.split(".").slice(0, 2).join("."),
        size: apk ? String(Math.round(apk.size / 1e6)) : null,
        at: Date.now(),
      };
      show(release);
      try { localStorage.setItem(KEY, JSON.stringify(release)); } catch (e) {}
    })
    .catch(() => {});
})();
