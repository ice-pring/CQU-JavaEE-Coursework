const WAKE_COUNT = 8;
const WAKE_LIFETIME = 600;
const TRAIL_INTERVAL = 95;
const INTERACTION_WINDOW = 720;
const IDLE_FRAME_INTERVAL = 1000 / 30;
const ACTIVE_FRAME_INTERVAL = 1000 / 60;
const MAX_PIXELS = 850_000;

const VERTEX_SOURCE = `#version 300 es
  const vec2 corners[3] = vec2[3](vec2(-1.0,-1.0), vec2(3.0,-1.0), vec2(-1.0,3.0));
  void main() { gl_Position = vec4(corners[gl_VertexID], 0.0, 1.0); }
`;

const FRAGMENT_SOURCE = `#version 300 es
  precision highp float;
  uniform vec2 u_resolution;
  uniform float u_time;
  uniform vec3 u_inks[5];
  uniform vec4 u_wakes[${WAKE_COUNT}];
  out vec4 outColor;

  float hash(vec2 p) {
    vec3 cell = fract(vec3(p.xyx) * 0.1031);
    cell += dot(cell, cell.yzx + 33.33);
    return fract((cell.x + cell.y) * cell.z);
  }
  float noise(vec2 p) {
    vec2 cell = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
      mix(hash(cell), hash(cell + vec2(1, 0)), f.x),
      mix(hash(cell + vec2(0, 1)), hash(cell + vec2(1, 1)), f.x), f.y
    );
  }
  float layeredNoise(vec2 p) {
    mat2 turn = mat2(0.78, -0.625, 0.625, 0.78);
    vec2 detail = turn * p * 2.1 + vec2(3.7, 6.2);
    return noise(p) * .59 + noise(detail) * .27 + noise(detail * 2.05) * .14;
  }
  float inkWeight(vec2 uv, vec2 center, vec2 aspect, float variation, float reach) {
    vec2 delta = (uv - center) * aspect;
    return exp(-dot(delta, delta) * reach + variation);
  }

  void main() {
    vec2 uv = gl_FragCoord.xy / u_resolution;
    vec2 aspect = vec2(u_resolution.x / u_resolution.y, 1.0);
    vec2 p = uv * vec2(clamp(aspect.x, .75, 1.9), 1.0);
    float t = u_time * .19;
    vec2 noisePair = vec2(
      layeredNoise(p * 2.2 + vec2(t * .27, -t * .12)),
      layeredNoise(p * 2.4 + vec2(8.7, 4.2) + vec2(-t * .19, t * .21))
    );
    vec2 q = uv + (noisePair - .5) * .34;
    q += vec2(sin(p.y * 7.4 + p.x + t), cos(p.x * 6.1 - p.y - t * .8)) * .018;

    float relief = 0.0;
    for (int i = 0; i < ${WAKE_COUNT}; i++) {
      vec4 wake = u_wakes[i];
      vec2 delta = (uv - wake.xy) * aspect;
      float influence = exp(-dot(delta, delta) * 185.0);
      q += (wake.zw * .13 + vec2(-delta.y, delta.x) * length(wake.zw)) * influence / aspect;
      relief += dot(wake.zw, delta) * influence * .75;
    }

    vec2 spread = vec2(clamp(sqrt(aspect.x), .8, 1.34), 1.0);
    vec4 dye = vec4(
      inkWeight(q, vec2(.11, .74), spread, (noisePair.y - .5) * 1.4, 13.0),
      inkWeight(q, vec2(.17, .15), spread, (noisePair.x - .5) * 1.45, 12.5),
      inkWeight(q, vec2(.66, .83), spread, (.5 - noisePair.x) * 1.2, 13.5),
      inkWeight(q, vec2(.90, .23), spread, (.5 - noisePair.y) * 1.35, 12.5)
    );
    float paper = .38 + inkWeight(q, vec2(.52, .43), spread, 0.0, 7.6) * .63;
    dye /= dot(dye, vec4(1)) + paper;
    float remaining = max(0.0, 1.0 - dot(dye, vec4(1)));
    vec3 color = u_inks[0] * remaining + u_inks[1] * dye.x + u_inks[2] * dye.y
      + u_inks[3] * dye.z + u_inks[4] * dye.w;
    float grain = (hash(gl_FragCoord.xy) - .5) * .012;
    outColor = vec4(clamp(color + relief + grain, 0.0, 1.0), 1.0);
  }
`;

function compile(gl, type, source) {
  const shader = gl.createShader(type);
  gl.shaderSource(shader, source);
  gl.compileShader(shader);
  if (gl.getShaderParameter(shader, gl.COMPILE_STATUS)) return shader;
  gl.deleteShader(shader);
  return null;
}

function prepare(gl) {
  const vertex = compile(gl, gl.VERTEX_SHADER, VERTEX_SOURCE);
  const fragment = compile(gl, gl.FRAGMENT_SHADER, FRAGMENT_SOURCE);
  const program = vertex && fragment ? gl.createProgram() : null;
  if (program) {
    gl.attachShader(program, vertex);
    gl.attachShader(program, fragment);
    gl.linkProgram(program);
  }
  if (vertex) gl.deleteShader(vertex);
  if (fragment) gl.deleteShader(fragment);
  if (!program) return null;
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
    gl.deleteProgram(program);
    return null;
  }
  const uniforms = Object.fromEntries(
    ['resolution', 'time', 'inks[0]', 'wakes[0]'].map((name) =>
      [name, gl.getUniformLocation(program, `u_${name}`)],
    ),
  );
  const vao = gl.createVertexArray();
  gl.useProgram(program);
  gl.bindVertexArray(vao);
  return { program, vao, uniforms };
}

function loginInks() {
  const styles = getComputedStyle(document.documentElement);
  return Float32Array.from(['paper', 'ink-a', 'ink-b', 'ink-c', 'ink-d'].flatMap((name) => {
    const hex = Number.parseInt(styles.getPropertyValue(`--auth-${name}`).trim().slice(1), 16);
    return [hex >> 16 & 255, hex >> 8 & 255, hex & 255];
  }), (channel) => channel / 255);
}

// 取自 AgriLoop 的液态色域思路，在一个绘制通道内合成色带和有限长度的指针扰动。
export function mountLoginMotion(root, canvas) {
  const stage = root.querySelector('.auth-orbit-stage');
  const controller = new AbortController();
  const { signal } = controller;
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  const gl = canvas.getContext('webgl2', {
    alpha: false, antialias: false, depth: false, stencil: false, powerPreference: 'low-power',
  });
  if (!gl) return () => controller.abort();

  let scene = prepare(gl);
  let nextInks = loginInks();
  const inks = nextInks.slice();
  const wakes = [];
  const wakeValues = new Float32Array(WAKE_COUNT * 4);
  const pointer = { x: .5, y: .5, targetX: .5, targetY: .5, dx: 0, dy: 0, inside: false };
  let frame = 0;
  let lastFrame = 0;
  let nextDraw = 0;
  let lastMovement = -Infinity;
  let elapsed = 0;
  let pageActive = true;
  let parallaxX = 0;
  let parallaxY = 0;

  function paint(now) {
    if (!scene) return;
    const { uniforms } = scene;
    wakeValues.fill(0);
    wakeValues.set([pointer.x, pointer.y, pointer.dx, pointer.dy]);
    for (const [index, wake] of wakes.entries()) {
      const age = now - wake.time;
      const fade = Math.min(1, age / 75) * Math.max(0, 1 - age / WAKE_LIFETIME) ** 2;
      wakeValues.set([wake.x, wake.y, wake.dx * fade, wake.dy * fade], (index + 1) * 4);
    }
    gl.uniform2f(uniforms.resolution, canvas.width, canvas.height);
    gl.uniform1f(uniforms.time, elapsed);
    gl.uniform3fv(uniforms['inks[0]'], inks);
    gl.uniform4fv(uniforms['wakes[0]'], wakeValues);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    canvas.classList.add('is-live');
  }

  function resize() {
    if (!scene) return;
    const width = canvas.clientWidth;
    const height = canvas.clientHeight;
    if (!width || !height) return;
    // 背景没有可读文字，限制帧率和像素数可减少移动设备的绘制开销。
    const scale = Math.min(1, Math.sqrt(MAX_PIXELS / (width * height)));
    canvas.width = Math.max(1, Math.round(width * scale));
    canvas.height = Math.max(1, Math.round(height * scale));
    gl.viewport(0, 0, canvas.width, canvas.height);
    paint(performance.now());
  }

  function canAnimate() {
    return scene && !reduced.matches && !document.hidden && pageActive;
  }
  // 当前扰动逐帧跟随指针，留在原地的轨迹点先淡入再消散。
  function followPointer(now, delta) {
    let dx = 0;
    let dy = 0;
    if (pointer.inside) {
      const follow = 1 - Math.exp(-delta * 25);
      const stepX = (pointer.targetX - pointer.x) * follow;
      const stepY = (pointer.targetY - pointer.y) * follow;
      pointer.x += stepX;
      pointer.y += stepY;
      dx = stepX * canvas.width / canvas.height / delta;
      dy = stepY / delta;
      const scale = Math.min(.18, .68 / Math.max(Math.hypot(dx, dy), .001));
      dx *= scale;
      dy *= scale;
    }
    const response = 1 - Math.exp(-delta * 19);
    pointer.dx += (dx - pointer.dx) * response;
    pointer.dy += (dy - pointer.dy) * response;
    while (wakes.length && now - wakes[0].time >= WAKE_LIFETIME) wakes.shift();
    if (pointer.inside && Math.hypot(pointer.dx, pointer.dy) > .035 &&
        now - (wakes.at(-1)?.time ?? -Infinity) >= TRAIL_INTERVAL) {
      if (wakes.length === WAKE_COUNT - 1) wakes.shift();
      wakes.push({ x: pointer.x, y: pointer.y, dx: pointer.dx * .58, dy: pointer.dy * .58, time: now });
    }
    const targetX = pointer.inside ? pointer.targetX * 2 - 1 : 0;
    const targetY = pointer.inside ? 1 - pointer.targetY * 2 : 0;
    parallaxX += (targetX - parallaxX) * response;
    parallaxY += (targetY - parallaxY) * response;
    stage.style.setProperty('--auth-parallax-x', `${(parallaxX * 6).toFixed(2)}px`);
    stage.style.setProperty('--auth-parallax-y', `${(parallaxY * 4).toFixed(2)}px`);
  }
  function tick(now) {
    frame = 0;
    if (!canAnimate()) return;
    const delta = lastFrame ? Math.min(Math.max((now - lastFrame) / 1000, .001), .06) : 1 / 60;
    lastFrame = now;
    elapsed += delta;
    if (pointer.inside || wakes.length || Math.abs(parallaxX) + Math.abs(parallaxY) > .001 ||
        Math.abs(pointer.dx) + Math.abs(pointer.dy) > .001) followPointer(now, delta);
    const colorBlend = 1 - Math.exp(-delta * 5.4);
    for (let i = 0; i < inks.length; i++) inks[i] += (nextInks[i] - inks[i]) * colorBlend;
    // 鼠标移动及尾迹散开时提高刷新率，静置后恢复低频绘制。
    const interval = now - lastMovement < INTERACTION_WINDOW ? ACTIVE_FRAME_INTERVAL : IDLE_FRAME_INTERVAL;
    if (now + 1.5 >= nextDraw) {
      nextDraw = Math.max(now - interval / 2, nextDraw) + interval;
      paint(now);
    }
    frame = requestAnimationFrame(tick);
  }

  function syncMotion() {
    if (canAnimate()) {
      if (!frame) frame = requestAnimationFrame(tick);
      return;
    }
    cancelAnimationFrame(frame);
    frame = lastFrame = nextDraw = 0;
    pointer.inside = false;
    pointer.dx = pointer.dy = 0;
    lastMovement = -Infinity;
    wakes.length = 0;
    parallaxX = parallaxY = 0;
    stage.style.removeProperty('--auth-parallax-x');
    stage.style.removeProperty('--auth-parallax-y');
    inks.set(nextInks);
    if (!document.hidden && pageActive && canvas.clientWidth) paint(performance.now());
  }
  function paletteChanged() {
    nextInks = loginInks();
    syncMotion();
  }
  function pointerMoved(event) {
    if (event.pointerType !== 'mouse' || !canAnimate() || !canvas.clientWidth || !canvas.clientHeight) return;
    pointer.targetX = event.clientX / canvas.clientWidth;
    pointer.targetY = 1 - event.clientY / canvas.clientHeight;
    if (!pointer.inside) {
      pointer.x = pointer.targetX;
      pointer.y = pointer.targetY;
      pointer.dx = pointer.dy = 0;
      pointer.inside = true;
    }
    const now = performance.now();
    if (now - lastMovement >= INTERACTION_WINDOW) nextDraw = Math.min(nextDraw, now);
    lastMovement = now;
  }

  const resizeObserver = new ResizeObserver(resize);
  resizeObserver.observe(canvas);
  const appearanceObserver = new MutationObserver(paletteChanged);
  appearanceObserver.observe(document.documentElement, {
    attributes: true, attributeFilter: ['data-palette', 'data-theme'],
  });
  reduced.addEventListener('change', syncMotion, { signal });
  document.addEventListener('visibilitychange', syncMotion, { signal });
  document.addEventListener('pointermove', pointerMoved, { passive: true, signal });
  document.documentElement.addEventListener('pointerleave', () => {
    pointer.inside = false;
  }, { signal });
  window.addEventListener('pagehide', () => { pageActive = false; syncMotion(); }, { signal });
  window.addEventListener('pageshow', () => { pageActive = true; syncMotion(); }, { signal });
  canvas.addEventListener('webglcontextlost', (event) => {
    event.preventDefault();
    scene = null;
    canvas.classList.remove('is-live');
    syncMotion();
  }, { signal });
  canvas.addEventListener('webglcontextrestored', () => {
    scene = prepare(gl);
    resize();
    syncMotion();
  }, { signal });
  resize();
  syncMotion();

  return () => {
    controller.abort();
    cancelAnimationFrame(frame);
    resizeObserver.disconnect();
    appearanceObserver.disconnect();
    if (scene) {
      gl.deleteVertexArray(scene.vao);
      gl.deleteProgram(scene.program);
    }
  };
}
