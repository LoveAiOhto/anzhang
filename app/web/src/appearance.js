import { computed, onUnmounted, reactive, ref } from 'vue'

export const appearancePresets = {
  forest: {
    label: '森林绿',
    accent: '#16483a',
    accentRgb: '22, 72, 58',
    onAccent: '#ffffff',
    accentSoft: '#d8f1d9',
    paper: '#f3f7f2',
    surface: '#ffffff',
    surfaceRgb: '255, 255, 255',
    border: '#d9e4d9',
    muted: '#5d7163',
    text: '#183126',
    lime: '#d6f49a',
    danger: '#a33d32',
    shadow: '0 12px 30px rgba(29, 67, 49, .10)',
  },
  ocean: {
    label: '海湾蓝',
    accent: '#14536b',
    accentRgb: '20, 83, 107',
    onAccent: '#ffffff',
    accentSoft: '#d7eff6',
    paper: '#f1f8fa',
    surface: '#ffffff',
    surfaceRgb: '255, 255, 255',
    border: '#d5e6eb',
    muted: '#5a7380',
    text: '#15333f',
    lime: '#b9efff',
    danger: '#a7463f',
    shadow: '0 12px 30px rgba(17, 74, 96, .10)',
  },
  lavender: {
    label: '雾紫',
    accent: '#584178',
    accentRgb: '88, 65, 120',
    onAccent: '#ffffff',
    accentSoft: '#eee3fb',
    paper: '#f8f5fc',
    surface: '#ffffff',
    surfaceRgb: '255, 255, 255',
    border: '#e6dbf1',
    muted: '#756982',
    text: '#30243d',
    lime: '#e8d2ff',
    danger: '#a6475a',
    shadow: '0 12px 30px rgba(83, 55, 110, .11)',
  },
  graphite: {
    label: '石墨灰',
    accent: '#2b3439',
    accentRgb: '43, 52, 57',
    onAccent: '#ffffff',
    accentSoft: '#e2e8e9',
    paper: '#f1f3f4',
    surface: '#ffffff',
    surfaceRgb: '255, 255, 255',
    border: '#d9dfe1',
    muted: '#667176',
    text: '#20272b',
    lime: '#d7eba9',
    danger: '#a33f34',
    shadow: '0 12px 30px rgba(34, 44, 49, .10)',
  },
  sunset: {
    label: '落日橙',
    accent: '#9d4b2f',
    accentRgb: '157, 75, 47',
    onAccent: '#ffffff',
    accentSoft: '#fce2d0',
    paper: '#fff8f2',
    surface: '#ffffff',
    surfaceRgb: '255, 255, 255',
    border: '#f0ddd0',
    muted: '#806b5e',
    text: '#3e2920',
    lime: '#ffe0aa',
    danger: '#ac3940',
    shadow: '0 12px 30px rgba(132, 65, 37, .10)',
  },
}

const appearanceDefaults = {
  preset: 'forest',
  surface: 'solid',
  background: { blur: 0, opacity: 22, gradient: 18, fit: 'cover' },
  summary: { blur: 0, opacity: 72, gradient: 88, fit: 'cover' },
  list: { blur: 0, opacity: 84, gradient: 90, fit: 'cover' },
}

export const imageFramingDefaults = { positionX: 50, positionY: 50, zoom: 100 }
export const maxImageZoom = 250

const storageKey = 'anzuo-appearance'
const imageAreas = ['background', 'summary', 'list']
const imageStore = 'images'
export const surfaces = [
  { key: 'solid', label: '实心' },
  { key: 'glass', label: '毛玻璃' },
  { key: 'transparent', label: '透明' },
  { key: 'outline', label: '仅边框' },
]
export const imageFits = [
  { key: 'cover', label: '铺满' },
  { key: 'contain', label: '完整显示' },
  { key: 'tile', label: '平铺' },
]

function loadAppearance() {
  let saved
  try {
    saved = JSON.parse(localStorage.getItem(storageKey))
  } catch {
    saved = null
  }
  const appearance = {
    preset: Object.keys(appearancePresets).includes(saved?.preset) ? saved.preset : appearanceDefaults.preset,
    surface: surfaces.some(surface => surface.key === saved?.surface) ? saved.surface : appearanceDefaults.surface,
  }
  for (const area of imageAreas) {
    const config = saved?.[area]
    const defaults = appearanceDefaults[area]
    const fit = config?.fit || config?.mode
    const usesOldListDefaults = area === 'list' && config?.positionX == null
      && config?.opacity === 22 && config?.gradient === 24
    appearance[area] = {
      image: typeof config?.image === 'string' && config.image.startsWith('data:image/') ? config.image : '',
      blur: clamp(config?.blur ?? defaults.blur, 40),
      opacity: usesOldListDefaults ? defaults.opacity : clamp(config?.opacity ?? defaults.opacity, 100),
      gradient: usesOldListDefaults ? defaults.gradient : clamp(config?.gradient ?? defaults.gradient, 100),
      fit: imageFits.some(choice => choice.key === fit) ? fit : defaults.fit,
      positionX: clamp(config?.positionX ?? imageFramingDefaults.positionX, 100),
      positionY: clamp(config?.positionY ?? imageFramingDefaults.positionY, 100),
      zoom: Math.max(imageFramingDefaults.zoom, clamp(config?.zoom ?? imageFramingDefaults.zoom, maxImageZoom)),
    }
  }
  return appearance
}

function openImageStorage() {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('anzuo-appearance', 1)
    request.onupgradeneeded = () => request.result.createObjectStore(imageStore)
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}

async function imageTransaction(mode, operation) {
  const db = await openImageStorage()
  try {
    return await new Promise((resolve, reject) => {
      const transaction = db.transaction(imageStore, mode)
      const result = operation(transaction.objectStore(imageStore))
      transaction.oncomplete = () => resolve(result)
      transaction.onabort = () => reject(transaction.error)
    })
  } finally {
    db.close()
  }
}

function legacyImageBlob(source) {
  const parts = /^data:(image\/[^;,]+);base64,(.+)$/i.exec(source)
  if (!parts) return null
  try {
    const bytes = Uint8Array.from(atob(parts[2]), character => character.charCodeAt(0))
    return new Blob([bytes], { type: parts[1] })
  } catch {
    return null
  }
}

function clamp(value, max) {
  const number = Number(value)
  if (!Number.isFinite(number)) return 0
  return Math.min(max, Math.max(0, number))
}

function loadImage(url) {
  return new Promise((resolve, reject) => {
    const image = new Image()
    image.onload = resolve
    image.onerror = reject
    image.src = url
  })
}

export function useAppearance() {
  const appearance = reactive(loadAppearance())
  const appearanceMessage = ref('')
  const imageBusy = ref(false)
  const legacySources = {}
  let mounted = true
  for (const area of imageAreas) {
    if (appearance[area].image) legacySources[area] = appearance[area].image
  }
  const appearanceStyle = computed(() => {
    const colors = appearancePresets[appearance.preset]
    const style = {}
    for (const [name, value] of Object.entries(colors)) {
      if (name !== 'label') style[`--${name.replace(/[A-Z]/g, letter => `-${letter.toLowerCase()}`)}`] = value
    }
    return style
  })
  const surfaceClass = computed(() => `surface-${appearance.surface}`)
  const imageLayers = {
    background: appearance.background,
    summary: appearance.summary,
    list: appearance.list,
  }

  function persist(message = '') {
    try {
      const settings = { preset: appearance.preset, surface: appearance.surface }
      for (const area of imageAreas) {
        const { blur, opacity, gradient, fit, positionX, positionY, zoom } = appearance[area]
        settings[area] = { blur, opacity, gradient, fit, positionX, positionY, zoom, image: legacySources[area] }
      }
      localStorage.setItem(storageKey, JSON.stringify(settings))
      appearanceMessage.value = message
    } catch {
      appearanceMessage.value = '无法保存外观设置'
    }
  }

  async function reset() {
    appearance.preset = appearanceDefaults.preset
    appearance.surface = appearanceDefaults.surface
    for (const area of imageAreas) {
      Object.assign(appearance[area], appearanceDefaults[area], imageFramingDefaults)
      await removeImage(area)
    }
    persist('已恢复默认外观')
  }

  function showImage(area, url) {
    if (!mounted && url.startsWith('blob:')) {
      URL.revokeObjectURL(url)
      return
    }
    const previous = appearance[area].image
    if (previous.startsWith('blob:')) URL.revokeObjectURL(previous)
    appearance[area].image = url
  }

  async function restoreImages() {
    try {
      const migration = Object.keys(legacySources).length > 0
      const requests = await imageTransaction(migration ? 'readwrite' : 'readonly', store => imageAreas.map(area => {
        const request = store.get(area)
        const legacy = legacyImageBlob(legacySources[area])
        if (legacy) {
          request.onsuccess = () => {
            if (!request.result) store.put(legacy, area)
          }
        }
        return { area, request, legacy }
      }))
      for (const { area, request, legacy } of requests) {
        const blob = request.result ?? legacy
        if (blob instanceof Blob) showImage(area, URL.createObjectURL(blob))
        delete legacySources[area]
      }
      if (migration) persist()
    } catch {
      appearanceMessage.value = '无法读取本机图片'
    }
  }

  const imageReady = restoreImages()

  async function saveImage(area, file) {
    if (!file || imageBusy.value) return
    if (!file.type?.startsWith('image/')) {
      appearanceMessage.value = '请选择图片文件'
      return
    }
    if (file.size > 4 * 1024 * 1024) {
      appearanceMessage.value = '图片不能超过 4 MB'
      return
    }
    imageBusy.value = true
    const url = URL.createObjectURL(file)
    try {
      await loadImage(url)
    } catch {
      URL.revokeObjectURL(url)
      imageBusy.value = false
      appearanceMessage.value = '无法打开这张图片，请选择其他图片'
      return
    }
    try {
      await imageReady
      await imageTransaction('readwrite', store => store.put(file, area))
      showImage(area, url)
      delete legacySources[area]
      persist('图片已保存到本机')
    } catch {
      URL.revokeObjectURL(url)
      appearanceMessage.value = '无法保存图片，请检查可用存储空间'
    } finally {
      imageBusy.value = false
    }
  }

  async function removeImage(area) {
    if (imageBusy.value) return
    imageBusy.value = true
    try {
      await imageReady
      await imageTransaction('readwrite', store => store.delete(area))
      showImage(area, '')
      delete legacySources[area]
      persist('已移除本地图片')
    } catch {
      appearanceMessage.value = '无法移除本机图片'
    } finally {
      imageBusy.value = false
    }
  }

  onUnmounted(() => {
    mounted = false
    for (const area of imageAreas) showImage(area, '')
  })

  return {
    appearance,
    appearanceStyle,
    surfaceClass,
    imageLayers,
    appearanceMessage,
    imageBusy,
    saveImage,
    removeImage,
    reset,
    persist,
  }
}
