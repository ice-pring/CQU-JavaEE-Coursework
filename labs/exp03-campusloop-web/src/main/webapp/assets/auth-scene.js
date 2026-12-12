"use strict";

(() => {
  const canvas = document.querySelector("[data-auth-fluid]");
  const svg = document.querySelector(".auth-orbit-svg");
  const stage = document.querySelector(".auth-orbit-stage");
  const reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
  const finePointer = window.matchMedia("(pointer: fine)");
  let pageActive = true;

  const vertexSource = `#version 300 es
    const vec2 corners[3] = vec2[3](vec2(-1.0,-1.0),vec2(3.0,-1.0),vec2(-1.0,3.0));
    void main() { gl_Position = vec4(corners[gl_VertexID], 0.0, 1.0); }
  `;
  const fragmentSource = `#version 300 es
    precision highp float;
    uniform vec2 u_resolution;
    uniform vec2 u_pointer;
    uniform float u_time;
    uniform float u_dark;
    out vec4 outColor;

    float cloud(vec2 p, vec2 center, vec2 scale) {
      vec2 delta = (p - center) * scale;
      return exp(-dot(delta, delta));
    }
    void main() {
      vec2 uv = gl_FragCoord.xy / u_resolution;
      vec2 p = (uv - 0.5) * vec2(u_resolution.x / u_resolution.y, 1.0);
      float t = u_time * 0.18;
      p += vec2(sin(p.y * 2.7 + t) * 0.10, cos(p.x * 2.1 - t * 0.7) * 0.07);
      p += u_pointer * 0.022;

      vec2 a = vec2(-0.43 + sin(t * 0.66) * 0.18, 0.15 + cos(t * 0.48) * 0.13);
      vec2 b = vec2(0.55 + cos(t * 0.51) * 0.19, 0.38 + sin(t * 0.43) * 0.14);
      vec2 c = vec2(-0.06 + sin(t * 0.36) * 0.24, -0.42 + cos(t * 0.56) * 0.12);
      float mint = cloud(p, a, vec2(1.40, 1.60));
      float blue = cloud(p, b, vec2(1.10, 1.55));
      float warm = cloud(p, c, vec2(1.75, 2.20));

      vec3 base = mix(vec3(0.965,0.985,0.974), vec3(0.043,0.073,0.061), u_dark);
      vec3 mintColor = mix(vec3(0.65,0.86,0.77), vec3(0.065,0.27,0.21), u_dark);
      vec3 blueColor = mix(vec3(0.75,0.85,0.94), vec3(0.10,0.18,0.27), u_dark);
      vec3 warmColor = mix(vec3(0.97,0.90,0.75), vec3(0.24,0.23,0.12), u_dark);
      vec3 color = mix(base, mintColor, mint * 0.54);
      color = mix(color, blueColor, blue * 0.31);
      color = mix(color, warmColor, warm * 0.19);
      float grain = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898,78.233))) * 43758.5453) - 0.5;
      outColor = vec4(color + grain * 0.0035, 1.0);
    }
  `;

  function atmosphere() {
    const gl = canvas.getContext("webgl2", {
      alpha: false,
      antialias: false,
      depth: false,
      stencil: false,
      powerPreference: "low-power",
    });
    if (!gl) return null;

    function shader(type, source) {
      const value = gl.createShader(type);
      gl.shaderSource(value, source);
      gl.compileShader(value);
      if (gl.getShaderParameter(value, gl.COMPILE_STATUS)) return value;
      gl.deleteShader(value);
      return null;
    }
    const vertex = shader(gl.VERTEX_SHADER, vertexSource);
    const fragment = shader(gl.FRAGMENT_SHADER, fragmentSource);
    if (!vertex || !fragment) {
      if (vertex) gl.deleteShader(vertex);
      if (fragment) gl.deleteShader(fragment);
      return null;
    }
    const program = gl.createProgram();
    gl.attachShader(program, vertex);
    gl.attachShader(program, fragment);
    gl.linkProgram(program);
    gl.deleteShader(vertex);
    gl.deleteShader(fragment);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
      gl.deleteProgram(program);
      return null;
    }
    gl.useProgram(program);
    gl.bindVertexArray(gl.createVertexArray());
    const uniforms = Object.fromEntries(
      ["resolution", "pointer", "time", "dark"].map((name) => [
        name,
        gl.getUniformLocation(program, `u_${name}`),
      ]),
    );
    let active = false;
    let lost = false;
    let frame = 0;
    let lastDraw = 0;
    let elapsed = 0;
    let dark = document.documentElement.dataset.theme === "dark" ? 1 : 0;
    let targetDark = dark;
    const pointer = { x: 0, y: 0, targetX: 0, targetY: 0 };

    function paint() {
      if (lost) return;
      gl.uniform2f(uniforms.resolution, canvas.width, canvas.height);
      gl.uniform2f(uniforms.pointer, pointer.x, pointer.y);
      gl.uniform1f(uniforms.time, elapsed);
      gl.uniform1f(uniforms.dark, dark);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
      canvas.classList.add("is-live");
    }
    function resize() {
      const width = canvas.clientWidth;
      const height = canvas.clientHeight;
      // 背景是柔和色场，限制绘制分辨率即可保留观感，并减少高分屏开销。
      const ratio = Math.min(window.devicePixelRatio || 1, 1.25, 1440 / width);
      canvas.width = Math.max(1, Math.round(width * ratio));
      canvas.height = Math.max(1, Math.round(height * ratio));
      gl.viewport(0, 0, canvas.width, canvas.height);
      paint();
    }
    function tick(now) {
      frame = 0;
      if (!active || lost) return;
      if (!lastDraw || now - lastDraw >= 1000 / 30) {
        elapsed += lastDraw ? Math.min((now - lastDraw) / 1000, 0.1) : 0;
        lastDraw = now;
        dark += (targetDark - dark) * 0.16;
        pointer.x += (pointer.targetX - pointer.x) * 0.08;
        pointer.y += (pointer.targetY - pointer.y) * 0.08;
        stage.style.setProperty(
          "--auth-parallax-x",
          `${(pointer.x * 6).toFixed(2)}px`,
        );
        stage.style.setProperty(
          "--auth-parallax-y",
          `${(pointer.y * 4).toFixed(2)}px`,
        );
        paint();
      }
      frame = requestAnimationFrame(tick);
    }
    function setActive(value) {
      active = value && !lost;
      if (active && !frame) frame = requestAnimationFrame(tick);
      if (!active) {
        cancelAnimationFrame(frame);
        frame = 0;
        lastDraw = 0;
        pointer.x = pointer.y = pointer.targetX = pointer.targetY = 0;
        stage.style.setProperty("--auth-parallax-x", "0px");
        stage.style.setProperty("--auth-parallax-y", "0px");
      }
    }
    new ResizeObserver(resize).observe(canvas);
    new MutationObserver(() => {
      targetDark = document.documentElement.dataset.theme === "dark" ? 1 : 0;
      if (!active) {
        dark = targetDark;
        paint();
      }
    }).observe(document.documentElement, {
      attributes: true,
      attributeFilter: ["data-theme"],
    });
    document.addEventListener(
      "pointermove",
      (event) => {
        if (!finePointer.matches || reduced.matches) return;
        pointer.targetX = (event.clientX / innerWidth) * 2 - 1;
        pointer.targetY = (event.clientY / innerHeight) * 2 - 1;
      },
      { passive: true },
    );
    document.addEventListener("pointerleave", () => {
      pointer.targetX = pointer.targetY = 0;
    });
    canvas.addEventListener("webglcontextlost", (event) => {
      event.preventDefault();
      lost = true;
      setActive(false);
      canvas.classList.remove("is-live");
    });
    resize();
    return { setActive };
  }

  const renderer = atmosphere();
  function updateMotion() {
    const paused = reduced.matches || document.hidden || !pageActive;
    document.body.classList.toggle("auth-motion-paused", paused);
    if (paused) svg.pauseAnimations();
    else svg.unpauseAnimations();
    renderer?.setActive(!paused);
  }
  reduced.addEventListener("change", updateMotion);
  document.addEventListener("visibilitychange", updateMotion);
  window.addEventListener("pagehide", () => {
    pageActive = false;
    updateMotion();
  });
  window.addEventListener("pageshow", () => {
    pageActive = true;
    updateMotion();
  });
  updateMotion();
})();
