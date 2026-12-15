<script setup>
import { computed, reactive, ref } from 'vue'
import { Button, Cell, CellGroup, Dialog, Popup } from 'vant'
import ImageLayer from './ImageLayer.vue'
import { appearancePresets, imageFits, imageFramingDefaults, maxImageZoom, surfaces } from './appearance'
import './appearance.css'

const props = defineProps({
  appearanceState: { type: Object, required: true },
})
const emit = defineEmits(['close'])
const { appearance, appearanceMessage, imageBusy, persist, removeImage, reset, saveImage } = props.appearanceState
const paletteVisible = ref(false)
const resetVisible = ref(false)
const imageInput = ref(null)
const imageArea = ref('')

const areas = [
  { key: 'background', title: '页面背景' },
  { key: 'summary', title: '累计支出' },
  { key: 'list', title: '单笔账单卡片' },
]
const adjustments = [
  { key: 'blur', label: '模糊', max: 40, unit: ' px' },
  { key: 'opacity', label: '透明度', max: 100, unit: '%' },
  { key: 'gradient', label: '渐变透明', max: 100, unit: '%' },
]
const framingControls = [
  { key: 'zoom', label: '缩放', min: imageFramingDefaults.zoom, max: maxImageZoom },
  { key: 'positionX', label: '左右位置', min: 0, max: 100 },
  { key: 'positionY', label: '上下位置', min: 0, max: 100 },
]
const framingVisible = ref(false)
const framingArea = ref(areas[0])
const framingDraft = reactive({ ...imageFramingDefaults })
const framingSize = ref(null)
const framingLayer = computed(() => ({ ...appearance[framingArea.value.key], ...framingDraft }))

function selectPreset(key) {
  appearance.preset = key
  persist()
  paletteVisible.value = false
}

function selectSurface(key) {
  appearance.surface = key
  persist()
}

function openPicker(key) {
  imageArea.value = key
  appearanceMessage.value = ''
  imageInput.value?.click()
}

function onImage(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (file) saveImage(imageArea.value, file)
}

function clearImage(key) {
  imageArea.value = key
  removeImage(key)
}

function setFit(key, fit) {
  appearance[key].fit = fit
  persist()
}

function adjustmentValue(key, config) {
  return key === 'opacity' ? 100 - config.opacity : config[key]
}

function adjust(event, key, config) {
  const value = event.target.valueAsNumber
  config[key] = key === 'opacity' ? 100 - value : value
}

function openFraming(area) {
  const { positionX, positionY, zoom } = appearance[area.key]
  framingArea.value = area
  Object.assign(framingDraft, { positionX, positionY, zoom })
  framingSize.value = null
  if (area.key === 'background') {
    const { innerWidth, innerHeight } = window
    const scale = Math.min((innerWidth - 32) / innerWidth, 580 / innerWidth, 230 / innerHeight, .36)
    framingSize.value = { width: `${innerWidth * scale}px`, height: `${innerHeight * scale}px` }
  }
  framingVisible.value = true
}

function saveFraming() {
  Object.assign(appearance[framingArea.value.key], framingDraft)
  persist()
  framingVisible.value = false
}

function dismissOverlay() {
  if (framingVisible.value) {
    framingVisible.value = false
    return true
  }
  if (!resetVisible.value && !paletteVisible.value) return false
  resetVisible.value = false
  paletteVisible.value = false
  return true
}

function restoreDefaults() {
  imageArea.value = ''
  reset()
}

defineExpose({ dismissOverlay })
</script>

<template>
  <section class="appearance-page">
    <header class="appearance-page__topbar">
      <Button plain icon="arrow-left" aria-label="返回设置" @click="emit('close')" />
      <h1>外观与图片</h1>
      <Button plain icon="replay" aria-label="恢复默认" :disabled="imageBusy" @click="resetVisible = true" />
    </header>

    <div class="appearance-page__content">
      <CellGroup class="appearance-theme">
        <Cell
          title="应用颜色"
          is-link
          :border="false"
          role="button"
          tabindex="0"
          aria-haspopup="dialog"
          :aria-expanded="paletteVisible"
          @click="paletteVisible = true"
          @keydown.enter.prevent="paletteVisible = true"
          @keydown.space.prevent="paletteVisible = true"
        >
          <template #value>
            <span class="theme-value">
              <span :style="{ background: appearancePresets[appearance.preset].accent }" aria-hidden="true" />
              {{ appearancePresets[appearance.preset].label }}
            </span>
          </template>
        </Cell>
      </CellGroup>

      <section class="panel appearance-surfaces">
        <h2>卡片风格</h2>
        <div class="surface-picker" role="group" aria-label="卡片风格">
          <button
            v-for="surface in surfaces"
            :key="surface.key"
            type="button"
            class="surface-choice"
            :class="{ selected: appearance.surface === surface.key }"
            :aria-pressed="appearance.surface === surface.key"
            @click="selectSurface(surface.key)"
          >
            <span class="surface-sample" :class="'surface-sample--' + surface.key" aria-hidden="true">
              <span><i /><i /></span>
            </span>
            {{ surface.label }}
          </button>
        </div>
      </section>

      <section class="appearance-images">
        <h2>本地图片</h2>
        <p>图片仅保存在本机。</p>
        <input ref="imageInput" type="file" accept="image/*" hidden @change="onImage">

        <article v-for="area in areas" :key="area.key" class="panel appearance-image-card">
          <div class="appearance-image-card__head">
            <h3>{{ area.title }}</h3>
            <Button
              size="small"
              type="primary"
              plain
              icon="photo-o"
              :loading="imageBusy && imageArea === area.key"
              :disabled="imageBusy"
              @click="openPicker(area.key)"
            >{{ appearance[area.key].image ? '更换' : '选图' }}</Button>
          </div>
          <template v-if="appearance[area.key].image">
            <div
              class="appearance-preview"
              :class="['appearance-preview--' + area.key, { 'expense-image-shade': area.key === 'list' }]"
            >
              <ImageLayer :layer="appearance[area.key]" />
              <div class="appearance-preview__sample" aria-hidden="true">
                <span v-if="area.key === 'summary'">¥128.00</span>
                <span v-else class="appearance-preview__lines"><i /><i /></span>
              </div>
              <Button
                class="appearance-preview__edit"
                size="small"
                aria-haspopup="dialog"
                :aria-label="area.title + '调整取景'"
                @click="openFraming(area)"
              >调整取景</Button>
            </div>
            <div v-for="control in adjustments" :key="control.key" class="appearance-adjustment">
              <label :for="area.key + '-' + control.key">
                {{ control.label }}
                <output>{{ adjustmentValue(control.key, appearance[area.key]) }}{{ control.unit }}</output>
              </label>
              <input
                :id="area.key + '-' + control.key"
                type="range"
                :max="control.max"
                :value="adjustmentValue(control.key, appearance[area.key])"
                @input="adjust($event, control.key, appearance[area.key])"
                @change="persist()"
              >
            </div>
            <div class="appearance-image-card__foot">
              <div class="fit-picker" role="group" :aria-label="area.title + '展示方式'">
                <button
                  v-for="fit in imageFits"
                  :key="fit.key"
                  type="button"
                  :aria-pressed="appearance[area.key].fit === fit.key"
                  @click="setFit(area.key, fit.key)"
                >{{ fit.label }}</button>
              </div>
              <Button size="small" plain :disabled="imageBusy" @click="clearImage(area.key)">移除</Button>
            </div>
          </template>
          <p v-if="imageArea === area.key && appearanceMessage" class="appearance-message" role="status">{{ appearanceMessage }}</p>
        </article>
      </section>
      <p v-if="!imageArea && appearanceMessage" class="appearance-message" role="status">{{ appearanceMessage }}</p>
    </div>

    <Dialog
      v-model:show="resetVisible"
      title="恢复默认外观？"
      message="恢复默认配色和卡片风格，并移除已选图片。"
      show-cancel-button
      cancel-button-text="取消"
      confirm-button-text="恢复默认"
      confirm-button-color="var(--accent)"
      :close-on-click-overlay="false"
      :close-on-popstate="false"
      @confirm="restoreDefaults"
      @keydown.esc.stop.prevent="dismissOverlay"
    />

    <Popup
      v-model:show="framingVisible"
      position="bottom"
      round
      :close-on-popstate="false"
      aria-labelledby="framing-title"
      @keydown.esc.stop.prevent="dismissOverlay"
    >
      <div class="framing-popup">
        <div class="palette-popup__heading">
          <h2 id="framing-title">{{ framingArea.title }}取景</h2>
          <Button plain icon="cross" aria-label="关闭" @click="dismissOverlay" />
        </div>
        <div
          class="appearance-preview framing-preview"
          :class="['appearance-preview--' + framingArea.key, { 'expense-image-shade': framingArea.key === 'list' }]"
          :style="framingSize"
          aria-hidden="true"
        >
          <ImageLayer :layer="framingLayer" />
        </div>
        <div v-for="control in framingControls" :key="control.key" class="appearance-adjustment">
          <label :for="'framing-' + control.key">
            {{ control.label }}
            <output>{{ framingDraft[control.key] }}%</output>
          </label>
          <input
            :id="'framing-' + control.key"
            v-model.number="framingDraft[control.key]"
            type="range"
            :min="control.min"
            :max="control.max"
          >
        </div>
        <Button class="framing-save" block type="primary" @click="saveFraming">应用取景</Button>
      </div>
    </Popup>

    <Popup
      v-model:show="paletteVisible"
      position="bottom"
      round
      :close-on-popstate="false"
      aria-labelledby="palette-title"
      @keydown.esc.stop.prevent="dismissOverlay"
    >
      <div class="palette-popup">
        <div class="palette-popup__heading">
          <h2 id="palette-title">选择应用颜色</h2>
          <Button plain icon="cross" aria-label="关闭" @click="dismissOverlay" />
        </div>
        <div class="palette-grid" role="group" aria-label="应用颜色">
          <button
            v-for="(preset, key) in appearancePresets"
            :key="key"
            type="button"
            class="palette-swatch"
            :aria-pressed="appearance.preset === key"
            @click="selectPreset(key)"
          >
            <span class="palette-swatch__sample" :style="{ background: preset.accentSoft }" aria-hidden="true">
              <i :style="{ background: preset.accent }" />
              <i :style="{ background: preset.paper }" />
            </span>
            <span>{{ preset.label }}</span>
            <b v-if="appearance.preset === key" aria-hidden="true">✓</b>
          </button>
        </div>
      </div>
    </Popup>
  </section>
</template>
