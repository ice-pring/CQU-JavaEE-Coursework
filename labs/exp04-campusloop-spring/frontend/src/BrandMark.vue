<template>
  <svg viewBox="0 0 48 48" class="brand-mark" aria-hidden="true" focusable="false">
    <!-- 两套标志共用画布，由当前主题切换显示。 -->
    <g class="brand-standard" fill="none">
      <rect class="brand-tile" x="1" y="1" width="46" height="46" rx="16"/>
      <g class="brand-line" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <path d="m10 21 14-8 14 8v15l-14 8-14-8V21Z"/>
        <path d="m10 21 14 8 14-8M24 29v15M17 17l14 8"/>
        <path d="m10 21-4-6 14-8 4 6M38 21l4-6-14-8-4 6"/>
      </g>
    </g>
    <g class="brand-pixel" shape-rendering="crispEdges">
      <path class="sprite-tile" d="M7 2h34v4h5v36h-5v4H7v-4H2V6h5z"/>
      <path class="sprite-ink" d="M22 5h4v2h5v3h5v3h5v4h2v18h-5v3h-5v3h-5v3h-8v-3h-5v-3h-5v-3H5V17h2v-4h5v-3h5V7h5z"/>
      <path fill="#ffdc80" d="M22 9h4v2h5v3h5v3h-5v3h-5v3h-4v-3h-5v-3h-5v-3h5v-3h5z"/>
      <path fill="#e8ab55" d="M9 19h4v4h5v3h4v13h-4v-3h-5v-3H9z"/>
      <path fill="#b96c45" d="M39 19v14h-4v3h-5v3h-4v-13h4v-3h5v-4z"/>
      <path fill="#fff1c2" d="M22 11h4v2h4v3h4v2h-4v-2h-4v-3h-4z"/>
      <path class="sprite-ink" d="M13 26h2v2h-2zM17 29h2v2h-2z"/>
    </g>
  </svg>
</template>
