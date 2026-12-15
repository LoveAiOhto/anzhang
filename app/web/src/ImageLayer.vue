<script setup>
import { computed } from 'vue'

const props = defineProps({
  layer: { type: Object, default: null },
})

const layerStyle = computed(() => {
  const { gradient, opacity } = props.layer
  const fade = gradient
    ? `linear-gradient(to right, rgba(0, 0, 0, ${1 - gradient / 100}) 0%, #000 100%)`
    : undefined
  return { opacity: opacity / 100, maskImage: fade, WebkitMaskImage: fade }
})

const photoStyle = computed(() => {
  const { image, fit, blur, positionX, positionY, zoom } = props.layer
  const position = `${positionX}% ${positionY}%`
  return {
    backgroundImage: `url("${image}")`,
    backgroundSize: fit === 'tile' ? 'auto' : fit,
    backgroundRepeat: fit === 'tile' ? 'repeat' : 'no-repeat',
    backgroundPosition: position,
    transform: zoom > 100 ? `scale(${zoom / 100})` : undefined,
    transformOrigin: position,
    filter: blur ? `blur(${blur}px)` : undefined,
  }
})
</script>

<template>
  <div
    v-if="layer?.image"
    class="image-layer"
    :style="layerStyle"
    aria-hidden="true"
  >
    <div class="image-layer__photo" :style="photoStyle" />
  </div>
</template>

<style scoped>
.image-layer, .image-layer__photo {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  pointer-events: none;
}
.image-layer { overflow: hidden; }
</style>
