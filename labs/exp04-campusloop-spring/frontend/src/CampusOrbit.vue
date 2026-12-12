<script setup>
import { onMounted, onUnmounted, ref, useId, watch } from 'vue'
import BrandMark from './BrandMark.vue'

const props = defineProps({ animated: Boolean })
const figure = ref()
const svg = ref()
const paused = ref(true)
const id = useId()
const trackOne = `${id}-track-one`
const trackTwo = `${id}-track-two`
const glow = `${id}-glow`
const reduced = matchMedia('(prefers-reduced-motion: reduce)')
let visible = false
let observer

function syncMotion() {
  paused.value = !props.animated || !visible || document.hidden || reduced.matches
  if (paused.value) svg.value.pauseAnimations?.()
  else svg.value.unpauseAnimations?.()
}

// 轨道插图离开视口、切到后台或启用减弱动态效果时，暂停 CSS 与 SVG 动画。
onMounted(() => {
  observer = new IntersectionObserver(([entry]) => {
    visible = entry.isIntersecting
    syncMotion()
  })
  observer.observe(figure.value)
  document.addEventListener('visibilitychange', syncMotion)
  reduced.addEventListener('change', syncMotion)
  syncMotion()
})
watch(() => props.animated, syncMotion, { flush: 'post' })
onUnmounted(() => {
  observer.disconnect()
  document.removeEventListener('visibilitychange', syncMotion)
  reduced.removeEventListener('change', syncMotion)
})
</script>

<template>
  <div ref="figure" class="auth-orbit" :class="{ 'auth-motion-paused': paused }" aria-hidden="true"><div class="auth-orbit-stage">
          <svg ref="svg" class="auth-orbit-svg" viewBox="0 0 420 300" xmlns="http://www.w3.org/2000/svg">
            <defs>
              <path :id="trackOne" d="M-170,0 A170,74 0 1 1 170,0 A170,74 0 1 1 -170,0" pathLength="1000"/>
              <path :id="trackTwo" d="M164,0 A164,83 0 1 0 -164,0 A164,83 0 1 0 164,0" pathLength="1000"/>
              <filter :id="glow" x="-150%" y="-150%" width="400%" height="400%"><feGaussianBlur stdDeviation="3"/></filter>
            </defs>
            <g transform="translate(210 150) rotate(-20)">
              <use class="auth-orbit-line" :href="`#${trackOne}`"/>
              <use class="auth-orbit-trail auth-orbit-trail-one" :href="`#${trackOne}`"/>
              <g v-if="animated"><circle class="auth-orbit-point-halo" r="7" :filter="`url(#${glow})`"/><circle class="auth-orbit-point" r="3.2"/><animateMotion dur="14s" repeatCount="indefinite"><mpath :href="`#${trackOne}`"/></animateMotion></g>
            </g>
            <g transform="translate(210 150) rotate(23)">
              <use class="auth-orbit-line auth-orbit-line-two" :href="`#${trackTwo}`"/>
              <use class="auth-orbit-trail auth-orbit-trail-two" :href="`#${trackTwo}`"/>
              <g v-if="animated"><circle class="auth-orbit-point-halo" r="6" :filter="`url(#${glow})`"/><circle class="auth-orbit-point auth-orbit-point-two" r="2.6"/><animateMotion dur="19s" repeatCount="indefinite"><mpath :href="`#${trackTwo}`"/></animateMotion></g>
            </g>
            <g class="auth-box-float"><g class="auth-box-art"><BrandMark x="137" y="77" width="146" height="146" /></g></g>
            <g class="pixel-orbit-stars" shape-rendering="crispEdges">
              <path d="M115 44h6v6h6v6h-6v6h-6v-6h-6v-6h6zM291 222h6v6h6v6h-6v6h-6v-6h-6v-6h6zM320 103h4v4h-4zM84 227h5v5h-5zM272 52h5v5h-5zM156 250h5v5h-5z"/>
            </g>
            <g transform="translate(50 112) rotate(10)"><g class="auth-orbit-icon auth-orbit-headphones"><rect x="-23" y="-23" width="46" height="46" rx="15"/><use href="/assets/icons/symbols.svg#headphones" x="-13" y="-13" width="26" height="26"/></g></g>
            <g transform="translate(350 55) rotate(-12)"><g class="auth-orbit-icon auth-orbit-book"><rect x="-23" y="-23" width="46" height="46" rx="15"/><use href="/assets/icons/symbols.svg#menu_book" x="-13" y="-13" width="26" height="26"/></g></g>
            <g transform="translate(349 247) rotate(12)"><g class="auth-orbit-icon auth-orbit-camera"><rect x="-23" y="-23" width="46" height="46" rx="15"/><use href="/assets/icons/symbols.svg#photo_camera" x="-13" y="-13" width="26" height="26"/></g></g>
          </svg>
        </div>
        </div>
</template>
