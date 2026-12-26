const $ = selector => document.querySelector(selector);
const $$ = selector => [...document.querySelectorAll(selector)];
const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x));
const mix = (a, b, k) => a + (b - a) * k;
const smooth = (x, a, b) => {
  x = clamp((x - a) / (b - a));
  return x * x * (3 - 2 * x);
};
const clockText = hours => {
  const minutes = Math.round((((hours % 24) + 24) % 24) * 60) % 1440;
  return String(Math.floor(minutes / 60)).padStart(2, "0") + ":" + String(minutes % 60).padStart(2, "0");
};
const icon = (name, extra = "") => `<svg class="i ${extra}" viewBox="0 0 24 24" aria-hidden="true"><use href="#${name}"/></svg>`;
const put = (el, text) => {
  if (el.shownText === text) return;
  el.shownText = text;
  el.textContent = text;
};

const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
const scheme = matchMedia("(prefers-color-scheme: dark)");
const palette = () => PAL[scheme.matches ? "dark" : "light"];

(() => {
  const now = new Date();
  const hour = now.getHours() + now.getMinutes() / 60;
  const night = hour >= 21 || hour < 6.4;
  const [from, to] = night
    ? ["#a79ff0", "#c9c4f7"]
    : hour < 10
      ? ["#ff9e80", "#f9b6c8"]
      : hour < 17.5
        ? ["#ffc23d", "#ffdd8a"]
        : ["#ff7e4d", "#ee8fb4"];
  const paint = () => {
    const dark = scheme.matches;
    const sky = `linear-gradient(${night ? 150 : 205}deg, ${from}${dark ? "b0" : ""}, ${from}${dark ? "70" : "9e"} 38%, ${from}1c 78%, ${from}00)`;
    $("#disc").style.background = sky;
    $("#psun").style.background = sky;
  };
  $("#phi").textContent = night ? TEXT.hi.night : hour < 12 ? TEXT.hi.morning : TEXT.hi.afternoon;
  $("#pclock").textContent = clockText(hour);
  scheme.addEventListener("change", paint);
  paint();
})();

(() => {
  const PLACES = {
    stt: { icon: "i-ear", android: "phone", parakeet: "phone", cloud: "cloud" },
    llm: { icon: "i-brain", provider: "cloud", claw: "home", lan: "home" },
    tts: { icon: "i-voice", android: "phone", phonon: "phone", cloud: "cloud" },
  };
  const parts = Object.keys(PLACES);
  const blocks = {};
  for (const part of parts) {
    const block = document.createElement("div");
    block.className = "block";
    block.innerHTML = `<b>${icon(PLACES[part].icon)}${TEXT.part[part].name}</b><small></small>`;
    blocks[part] = block;
  }
  const sentence = text => text[0].toUpperCase() + text.slice(1) + ".";
  const list = (items, comma) => {
    if (items.length < 2) return items[0];
    return items.slice(0, -1).join(comma + " ") + (comma === ";" ? ";" : "") + TEXT.and + items.at(-1);
  };
  const chosen = part => $(`input[name=${part}]:checked`).value;

  const show = animate => {
    const before = {};
    if (animate) for (const part of parts) before[part] = blocks[part].getBoundingClientRect();
    for (const part of parts) {
      const value = chosen(part);
      const text = TEXT.part[part][value];
      blocks[part].querySelector("small").textContent = text;
      $(`[data-zone=${PLACES[part][value]}]`).append(blocks[part]);
      $(`input[name=${part}]`).closest("fieldset").querySelector(".where").textContent = text;
    }
    if (animate && !still) {
      for (const part of parts) {
        const after = blocks[part].getBoundingClientRect();
        const dx = before[part].left - after.left;
        const dy = before[part].top - after.top;
        if (dx || dy) {
          blocks[part].animate([{ transform: `translate(${dx}px, ${dy}px)` }, { transform: "none" }], {
            duration: 520,
            easing: "cubic-bezier(.16, 1, .3, 1)",
          });
        }
      }
    }

    const [stt, llm, tts] = parts.map(chosen);
    const out = [TEXT.out[llm]];
    if (stt === "cloud") out.unshift(TEXT.out.audio);
    if (tts === "cloud") out.push(TEXT.out.reply);
    $("#s-out").textContent = sentence(list(out, ";")) + (stt === "cloud" ? "" : TEXT.out.voiceStays);

    const need = [TEXT.need[llm]];
    if (stt === "parakeet" && tts === "phonon") need.push(TEXT.need.both);
    else if (stt === "parakeet") need.push(TEXT.need.parakeet);
    else if (tts === "phonon") need.push(TEXT.need.phonon);
    if ((stt === "cloud" || tts === "cloud") && llm !== "provider") need.push(TEXT.need.voiceKey);
    $("#s-need").textContent = sentence(list(need, ","));

    const pay = [];
    if (llm !== "lan") pay.push(TEXT.pay[llm]);
    if (stt === "cloud") pay.push(TEXT.pay.stt);
    if (tts === "cloud") pay.push(TEXT.pay.tts);
    $("#s-pay").textContent = pay.length ? sentence(list(pay, ",")) + TEXT.pay.free : TEXT.pay.nothing;

    const set = [stt, tts, llm].join();
    $$(".presets button").forEach(button => {
      button.classList.toggle("on", button.dataset.set === set);
      button.setAttribute("aria-pressed", button.dataset.set === set);
    });
  };

  $$(".picks input").forEach(input => input.addEventListener("change", () => show(true)));
  $$(".presets button").forEach(button =>
    button.addEventListener("click", () => {
      const [stt, tts, llm] = button.dataset.set.split(",");
      for (const [part, value] of Object.entries({ stt, tts, llm })) $(`input[name=${part}][value=${value}]`).checked = true;
      show(true);
    }),
  );
  show(false);
})();

(() => {
  const day = $(".day");
  const scenes = $$(".scenes article");
  const sun = $("#sun");
  const red = $("#sun b");
  const moon = $("#moon");
  const dusk = $(".s-dusk");
  const night = $(".s-night");
  const clock = $("#clock");
  let top = 0,
    length = 1,
    width = 0,
    height = 0,
    sunWidth = 0,
    moonWidth = 0;
  let scene = 0,
    visible = false,
    queued = false;

  const measure = () => {
    width = innerWidth;
    height = innerHeight;
    top = day.offsetTop;
    length = day.offsetHeight - height;
    sunWidth = sun.offsetWidth;
    moonWidth = moon.offsetWidth;
  };
  const paint = () => {
    queued = false;
    const p = clamp((scrollY - top) / length);
    const hour = p < 0.5 ? mix(7.667, 18.5, p * 2) : mix(18.5, 23.25, p * 2 - 1);
    const dark = smooth(p, 0.66, 0.8);
    const k = clamp(p / 0.76);
    const sunX = width * (0.04 + 0.8 * k) - sunWidth * 0.1;
    const sunY = height * (0.42 - 0.32 * Math.sin(Math.PI * k)) + height * 0.85 * smooth(p, 0.62, 0.8);
    sun.style.transform = `translate3d(${sunX}px, ${sunY}px, 0)`;
    red.style.opacity = smooth(p, 0.3, 0.52);
    dusk.style.opacity = smooth(p, 0.28, 0.5);
    night.style.opacity = dark;
    moon.style.opacity = dark;
    moon.style.transform = `translate3d(${width * 0.72 - moonWidth * 0.2}px, ${height * (0.34 - 0.2 * smooth(p, 0.68, 1))}px, 0)`;
    put(clock, clockText(Math.round(hour * 12) / 12));
    const next = p < 0.3 ? 0 : p < 0.7 ? 1 : 2;
    if (next === scene) return;
    scenes[scene].classList.remove("on");
    scenes[next].classList.add("on");
    scene = next;
    day.classList.toggle("night", scene === 2);
  };
  const refresh = () => {
    measure();
    paint();
  };
  new IntersectionObserver(entries => {
    visible = entries.at(-1).isIntersecting;
    if (visible) paint();
  }).observe(day);
  addEventListener(
    "scroll",
    () => {
      if (!visible || queued) return;
      queued = true;
      requestAnimationFrame(paint);
    },
    { passive: true },
  );
  addEventListener("resize", refresh);
  addEventListener("load", refresh);
  document.fonts.ready.then(refresh);
  refresh();
})();

const LIGHTS = ["wRing", "wComet", "wSpk", "wSplit"];
const LIGHT_OF = { listen: "wRing", think: "wComet", speak: "wSpk", ask: "wSpk" };
const newLight = () => ({ open: 0, wRing: 0, wComet: 0, wSpk: 0, wSplit: 0, wErr: 0, alpha: 0, hold: 0, gone: 0 });
const ease = (light, name, to, dt, tau) => {
  light[name] += (to - light[name]) * (1 - Math.exp(-dt / tau));
};
const voice = t =>
  clamp(
    Math.pow(Math.abs(Math.sin(t * 9.1) * 0.7 + Math.sin(t * 14.3 + 1) * 0.45), 1.2) * (0.55 + 0.45 * Math.sin(t * 1.7 + 0.6)) * 1.15 +
      0.08,
  );
const follow = (level, to, dt) => level + (to - level) * (1 - Math.exp(-dt / (to > level ? 0.045 : 0.16)));
const shine = (light, mode, dt) => {
  for (const name of LIGHTS) {
    if (light.alpha < 0.02) light[name] = +(name === mode);
    else ease(light, name, +(name === mode), dt, 0.11);
  }
  light.alpha = Math.min(1, light.alpha + dt / 0.13);
  if (mode === "wSpk") ease(light, "open", 0.32, dt, 0.16);
  else light.open = Math.min(1, light.open + (dt / 0.5) * (1.15 - light.open * 0.75));
};
const close = (light, dt) => {
  light.open = Math.max(0, light.open - dt / 0.5);
  if (light.open < 0.12) light.alpha = Math.max(0, light.alpha - dt / 0.12);
};
const showSteps = (host, scene, t, lead) => {
  scene.steps.forEach(([name, text], i) => {
    const from = lead + (i * (scene.time - lead * 1.8)) / scene.steps.length;
    if (t > from && host.children.length === i) host.insertAdjacentHTML("beforeend", `<li>${icon(name)}${text}</li>`);
    const item = host.children[i];
    if (item && !item.done && t > from + ((scene.time - 0.6) / scene.steps.length) * 0.78) {
      item.done = true;
      item.insertAdjacentHTML("beforeend", icon("i-check", "done"));
    }
  });
};

const demo = (() => {
  const over = $("#over");
  const label = $("#olabel");
  const said = $("#osay");
  const steps = $("#osteps");
  const reply = $("#oreply");
  const buttons = $("#oyn");
  const band = Band($("#light"));
  const state = { on: false, onEnd: null };
  let light = newLight();
  let scenes = [],
    index = 0,
    t = 0,
    time = 0,
    level = 0,
    last = 0;
  let request = "",
    ending = false,
    dismissed = false,
    opener = null;

  const enter = () => {
    const scene = scenes[index];
    const answers = scene.is === "ask" || scene.is === "speak";
    t = 0;
    steps.textContent = "";
    reply.textContent = "";
    buttons.hidden = scene.is !== "ask";
    said.classList.toggle("small", answers);
    if (scene.is === "listen") request = scene.text;
    put(said, scene.is === "listen" ? "" : request);
    put(label, { listen: TEXT.listening, think: TEXT.thinking, ask: TEXT.yesOrNo, speak: "" }[scene.is]);
    if (answers)
      reply.innerHTML = scene.text
        .split(" ")
        .map(word => `<span>${word} </span>`)
        .join("");
    if (scene.is === "ask") $("#oyes").focus({ preventScroll: true });
  };
  const end = byUser => {
    if (!state.on || ending) return;
    ending = true;
    dismissed = byUser;
    over.classList.remove("up");
  };
  const play = dt => {
    const scene = scenes[index];
    const words = (scene.text || "").split(" ");
    const mode = scene.is === "ask" && t > scene.text.length * 0.055 ? "wSplit" : LIGHT_OF[scene.is];
    shine(light, mode, dt);
    let aim = 0;
    if (scene.is === "listen") {
      if (t > 0.5 && t < scene.time - 0.35) aim = voice(t);
      put(said, words.slice(0, Math.ceil(clamp((t - 0.5) / (scene.time - 0.95)) * words.length)).join(" "));
    } else if (scene.is === "think") {
      showSteps(steps, scene, t, 0.25);
    } else {
      if (mode === "wSpk") aim = voice(t * 0.9 + 4) * 0.95;
      [...reply.children].forEach((word, i) => word.classList.toggle("s", i < t / 0.26));
    }
    level = follow(level, aim, dt);
    if (scene.is === "ask" || t <= scene.time) return;
    if (index + 1 < scenes.length) {
      index++;
      enter();
    } else {
      end(false);
    }
  };
  const leave = dt => {
    if (dismissed) {
      light.gone = Math.min(1, light.gone + dt / 0.2);
      light.alpha = Math.max(0, light.alpha - dt / 0.4);
    } else {
      close(light, dt);
    }
    if (light.alpha > 0) return;
    state.on = false;
    ending = false;
    over.classList.remove("on");
    opener?.focus?.({ preventScroll: true });
    state.onEnd?.();
  };
  const frame = now => {
    const dt = clamp((now - last) / 1000, 0, 0.05);
    last = now;
    t += dt;
    time += dt;
    if (ending) leave(dt);
    else play(dt);
    band?.draw({ ...light, T: time % 2400, lvl: level, soft: 0, still: +still }, palette(), innerWidth < 861 ? 44 : 22);
    if (state.on) requestAnimationFrame(frame);
  };
  const start = i => {
    if (state.on) return;
    state.on = true;
    scenes = TEXT.demo[i];
    index = 0;
    level = 0;
    light = newLight();
    opener = document.activeElement;
    over.classList.add("on", "up");
    enter();
    last = performance.now();
    requestAnimationFrame(frame);
  };
  const answer = yes => {
    const scene = scenes[index];
    if (!state.on || ending || scene.is !== "ask") return;
    scenes = [...scenes.slice(0, index + 1), ...(yes ? scene.yes : scene.no)];
    index++;
    enter();
  };

  $("#oyes").addEventListener("click", () => answer(true));
  $("#ono").addEventListener("click", () => answer(false));
  $("#oclose").addEventListener("click", () => end(true));
  addEventListener("keydown", event => {
    if (event.key === "Escape") end(true);
  });
  $$("[data-say]").forEach(button => button.addEventListener("click", () => start(+button.dataset.say)));
  return state;
})();

(() => {
  const phone = $(".phone");
  const you = $("#you");
  const bars = [...you.querySelectorAll("i")];
  const label = $("#tlabel");
  const said = $("#tsay");
  const steps = $("#tsteps");
  const reply = $("#treply");
  const hold = $("#hold");
  const WORD = 0.24;

  if (still) {
    const [question, , answer] = TEXT.hero[1];
    hold.remove();
    phone.classList.add("busy");
    said.classList.add("small");
    put(said, question.text);
    put(reply, answer.text);
    return;
  }

  const band = Band($("#tlight"));
  const light = newLight();
  let talk = 0,
    index = 0,
    t = 0,
    time = 0,
    wait = 1.1,
    level = 0,
    last = 0,
    raf = 0;
  let request = "",
    visible = false,
    held = false,
    closing = false,
    odd = false;

  const enter = () => {
    const scene = TEXT.hero[talk][index];
    t = 0;
    steps.textContent = "";
    reply.textContent = "";
    said.classList.toggle("small", scene.is === "ask" || scene.is === "speak");
    if (scene.is === "listen") request = scene.text;
    put(said, scene.is === "listen" ? "" : request);
    put(label, { listen: TEXT.listening, think: TEXT.thinking }[scene.is] || "");
  };
  const play = dt => {
    const scene = TEXT.hero[talk][index];
    const words = scene.text ? scene.text.split(" ") : [];
    const asked = scene.is === "ask" && t > words.length * WORD + 0.5;
    let speaking = false;
    t += dt;
    shine(light, asked ? "wSplit" : LIGHT_OF[scene.is], dt);
    if (scene.is === "listen") {
      speaking = t > 0.35 && t < scene.time - 0.45;
      put(said, words.slice(0, Math.ceil(clamp((t - 0.6) / (scene.time - 1.15)) * words.length)).join(" "));
    } else if (scene.is === "think") {
      showSteps(steps, scene, t, 0.15);
    } else {
      const count = Math.min(words.length, Math.floor(t / WORD) + 1);
      while (reply.children.length < count) {
        const word = document.createElement("span");
        word.textContent = words[reply.children.length] + " ";
        reply.append(word);
      }
    }
    if (scene.is === "ask") {
      speaking = t > scene.time - scene.answer && t < scene.time - 0.35;
      put(label, asked ? TEXT.yesOrNo : "");
      if (t > scene.time - 0.55) request = TEXT.yes;
    }
    const answering = LIGHT_OF[scene.is] === "wSpk" && t < words.length * WORD + 0.2;
    if (t > scene.time) {
      if (index + 1 < TEXT.hero[talk].length) {
        index++;
        enter();
      } else {
        closing = true;
        phone.classList.remove("busy");
      }
    }
    return { speaking, aim: speaking ? voice(time) : answering ? voice(time * 0.9 + 4) * 0.95 : 0 };
  };
  const rest = dt => {
    if (closing) {
      close(light, dt);
      if (light.alpha > 0) return;
      closing = false;
      talk = (talk + 1) % TEXT.hero.length;
      wait = 1.7;
      return;
    }
    wait -= dt;
    if (wait > 0) return;
    phone.classList.add("busy");
    index = 0;
    enter();
  };
  const frame = now => {
    raf = 0;
    if (!visible || held || demo.on) return;
    const dt = clamp((now - last) / 1000, 0, 0.05);
    last = now;
    time += dt;
    let speaking = false,
      aim = 0;
    if (closing || wait > 0) rest(dt);
    else ({ speaking, aim } = play(dt));
    level = follow(level, aim, dt);
    you.classList.toggle("on", speaking);
    if (speaking) {
      bars.forEach((bar, i) => {
        const size = 0.16 + 0.84 * clamp(level * (0.55 + 0.45 * Math.sin(time * (11 + i * 2.3) + i * 1.9)) * 1.25);
        bar.style.transform = `scaleY(${size.toFixed(3)})`;
      });
    }
    odd = !odd;
    if (odd) {
      const width = phone.offsetWidth;
      band?.draw({ ...light, T: time % 2400, lvl: level, soft: 0, still: 0 }, palette(), width * 0.12, 1.25, width / 430);
    }
    raf = requestAnimationFrame(frame);
  };
  const wake = () => {
    if (raf || !visible || held || demo.on) return;
    last = performance.now();
    raf = requestAnimationFrame(frame);
  };

  new IntersectionObserver(
    entries => {
      visible = entries.at(-1).isIntersecting;
      wake();
    },
    { threshold: 0.2 },
  ).observe(phone);
  demo.onEnd = wake;
  hold.addEventListener("click", () => {
    held = !held;
    hold.setAttribute("aria-label", held ? TEXT.resume : TEXT.pause);
    $("#holdp").setAttribute("d", held ? "M9 6l9 6-9 6z" : "M9 6v12M15 6v12");
    wake();
  });
})();

(() => {
  const SIZE = 110;
  const START = {
    me: [
      [0.42, 0.46],
      [0.53, 0.4],
      [0.5, 0.55],
      [0.62, 0.5],
      [0.44, 0.6],
    ],
    no: [
      [0.76, 0.3],
      [0.24, 0.7],
    ],
  };
  const canvas = $("#ear");
  const context = canvas.getContext("2d");
  const buffer = document.createElement("canvas");
  buffer.width = buffer.height = SIZE;
  const bufferContext = buffer.getContext("2d");
  const image = bufferContext.createImageData(SIZE, SIZE);
  const seconds = () => performance.now() / 1000;
  const point = ([x, y]) => ({ x, y, r: 0, born: seconds() });
  let points = { me: [], no: [] },
    ink = "me",
    until = 0,
    running = false,
    last = 0;

  const drawArea = () => {
    const [red, green, blue] = scheme.matches ? [240, 180, 76] : [217, 154, 43];
    const data = image.data;
    for (let y = 0, o = 0; y < SIZE; y++) {
      for (let x = 0; x < SIZE; x++, o += 4) {
        const px = (x + 0.5) / SIZE,
          py = (y + 0.5) / SIZE;
        let field = 0;
        for (const m of points.me) {
          const q = ((px - m.x) ** 2 + (py - m.y) ** 2) / (m.r * m.r + 1e-6);
          if (q < 6) field += Math.exp(-q * 1.5);
        }
        for (const n of points.no) field *= 1 - Math.exp(-((px - n.x) ** 2 + (py - n.y) ** 2) / 0.0062);
        const inside = smooth(field, 0.2, 0.34);
        const edge = Math.exp(-(((field - 0.28) / 0.05) ** 2));
        data[o] = red;
        data[o + 1] = green;
        data[o + 2] = blue;
        data[o + 3] = 255 * Math.min(1, inside * (0.16 + 0.2 * Math.min(1, field * 0.6)) + edge * 0.5);
      }
    }
    bufferContext.putImageData(image, 0, 0);
  };
  const draw = (now, dt) => {
    const scale = Math.min(devicePixelRatio || 1, 2);
    const width = canvas.clientWidth,
      height = canvas.clientHeight;
    if (canvas.width !== Math.round(width * scale) || canvas.height !== Math.round(height * scale)) {
      canvas.width = Math.round(width * scale);
      canvas.height = Math.round(height * scale);
    }
    for (const m of points.me) {
      let radius = 0.2;
      for (const n of points.no) radius = Math.min(radius, Math.max(0.045, Math.hypot(m.x - n.x, m.y - n.y) * 0.78));
      m.r += (radius - m.r) * (1 - Math.exp(-dt * 5));
    }
    drawArea();
    context.setTransform(scale, 0, 0, scale, 0, 0);
    context.clearRect(0, 0, width, height);
    context.imageSmoothingQuality = "high";
    context.drawImage(buffer, 0, 0, width, height);
    const dot = (p, radius) => {
      const age = clamp((now - p.born) / 0.5);
      context.beginPath();
      context.arc(p.x * width, p.y * height, radius * (1 + (1 - age) ** 2 * 2.4), 0, 7);
    };
    context.fillStyle = scheme.matches ? "#f0b44c" : "#b87a18";
    for (const m of points.me) {
      dot(m, 5);
      context.fill();
    }
    context.lineWidth = 2;
    context.strokeStyle = scheme.matches ? "#92867a" : "#85786c";
    for (const n of points.no) {
      dot(n, 6);
      context.stroke();
    }
  };
  const frame = now => {
    draw(now / 1000, clamp((now - last) / 1000, 0, 0.05));
    last = now;
    if (now < until) requestAnimationFrame(frame);
    else running = false;
  };
  const wake = () => {
    until = performance.now() + 1100;
    if (running) return;
    running = true;
    last = performance.now();
    requestAnimationFrame(frame);
  };
  const changed = () => {
    $("#earnote").textContent = TEXT.ear(points.me.length, points.no.length);
    wake();
  };
  const reset = empty => {
    points = { me: empty ? [] : START.me.map(point), no: empty ? [] : START.no.map(point) };
    changed();
  };

  const tools = $$(".tool");
  tools.forEach(tool =>
    tool.addEventListener("click", () => {
      const clear = tool.dataset.ink === "clear";
      ink = clear ? "me" : tool.dataset.ink;
      if (clear) reset(true);
      tools.forEach(other => other.classList.toggle("on", other.dataset.ink === ink));
    }),
  );
  canvas.addEventListener("click", event => {
    const box = canvas.getBoundingClientRect();
    const group = points[ink];
    group.push(point([(event.clientX - box.left) / box.width, (event.clientY - box.top) / box.height]));
    if (group.length > 16) group.shift();
    changed();
  });
  addEventListener("resize", wake);
  scheme.addEventListener("change", wake);
  reset(false);
})();

(() => {
  const fields = document.querySelectorAll("[data-release]");
  if (!fields.length) return;
  const KEY = "release";
  const MAX_AGE = 6 * 3600 * 1000;
  const show = release =>
    fields.forEach(el => {
      const value = release[el.dataset.release];
      if (value) el.textContent = value;
    });
  let cached = null;
  try {
    cached = JSON.parse(localStorage.getItem(KEY));
  } catch (e) {}
  if (cached) show(cached);
  if (cached && Date.now() - cached.at < MAX_AGE) return;
  fetch("https://api.github.com/repos/zlotny/marionette/releases/latest", { headers: { Accept: "application/vnd.github+json" } })
    .then(r => (r.ok ? r.json() : Promise.reject(r.status)))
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
      try {
        localStorage.setItem(KEY, JSON.stringify(release));
      } catch (e) {}
    })
    .catch(() => {});
})();
