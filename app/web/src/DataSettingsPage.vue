<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { Button, Dialog, Tag } from 'vant'

const props = defineProps({
  active: Boolean,
  browser: Boolean,
  settings: { type: Object, default: null },
  error: { type: String, default: '' },
  request: { type: Function, required: true },
})
const emit = defineEmits(['settings'])

const databaseTypes = [
  { value: 'POSTGRESQL', label: 'PostgreSQL', example: 'db.example.com:5432/anzuo' },
  { value: 'MYSQL', label: 'MySQL', example: 'db.example.com:3306/anzuo' },
]
const confirmations = {
  connect: {
    title: '测试连接并迁移账单？',
    message: '连接成功后，会按需创建数据库和账单表，并将手机 SQLite 的账单迁移到所选数据库。以后切回 SQLite 时，会先把远程账单同步回手机。',
    button: '开始测试',
  },
  disconnect: {
    title: '切回本机 SQLite？',
    message: '远程账单会先同步回手机。同步完成后，将清空连接、用户名和密码，继续使用本机 SQLite。',
    button: '迁回并切换',
  },
  localOnly: {
    title: '仅使用本机账单？',
    message: '确认后会清空连接设置并使用本机 SQLite。尚未同步到手机的账单会留在远程数据库。',
    button: '仅使用本机',
  },
  clear: {
    title: '清空连接设置？',
    message: '连接、用户名和密码将被清空。',
    button: '清空',
  },
  preview: {
    title: '连接表单预览',
    message: '请在 Android 应用中测试连接并迁移账单。',
    button: '知道了',
  },
}

const database = computed(() => props.settings?.database)
const busy = ref('')
const databaseError = ref('')
const showLocalOnly = ref(false)
const confirmation = ref('')
const dialogOpen = ref(false)
const dialog = computed(() => confirmations[confirmation.value])
const form = reactive({ type: 'POSTGRESQL', connection: '', username: '', password: '' })
const selectedType = computed(() => databaseTypes.find(({ value }) => value === form.type))
const hasInput = computed(() => Boolean(form.connection || form.username || form.password))
const savedPassword = computed(() => database.value?.enabled && database.value.type === form.type
  && database.value.connection === form.connection && database.value.username === form.username)

const status = computed(() => {
  const value = database.value
  if (props.browser) return { label: '浏览器账本', color: 'default' }
  if (busy.value === 'saveRemoteDatabase') return { label: '正在测试和迁移', color: 'primary' }
  if (busy.value) return { label: '正在切换', color: 'primary' }
  if (value?.connecting) return { label: '正在连接', color: 'primary' }
  if (value?.connected) return { label: (value.type === 'MYSQL' ? 'MySQL' : 'PostgreSQL') + ' 已连接', color: 'success' }
  if (value?.enabled) return { label: 'SQLite · 待同步', color: 'warning' }
  return { label: '本机 SQLite', color: 'default' }
})

function loadDatabase(value) {
  Object.assign(form, {
    type: value?.type === 'MYSQL' ? 'MYSQL' : 'POSTGRESQL',
    connection: value?.connection ?? '',
    username: value?.username ?? '',
    password: '',
  })
}

function dismissOverlay() {
  if (!dialogOpen.value) return false
  dialogOpen.value = false
  return true
}

function clearCredentials() {
  form.password = ''
  dismissOverlay()
}

defineExpose({ clearCredentials, dismissOverlay })

watch(database, (value, previous) => {
  if (value && !previous && !busy.value) loadDatabase(value)
}, { immediate: true })

watch(() => props.active, active => {
  if (!active) {
    clearCredentials()
  } else if (!busy.value) {
    loadDatabase(database.value)
    databaseError.value = ''
    showLocalOnly.value = false
  }
})

function ask(mode) {
  document.activeElement?.blur()
  confirmation.value = mode
  dialogOpen.value = true
}

function askDisconnect() {
  if (busy.value) return
  ask(!props.browser && database.value?.enabled ? 'disconnect' : 'clear')
}

function askToTest() {
  if (busy.value || (!props.browser && !props.settings)) return
  databaseError.value = ''
  if (!hasInput.value && database.value?.configured) {
    askDisconnect()
  } else if (!form.connection || !form.username) {
    databaseError.value = '请填写连接和用户名'
  } else {
    ask(props.browser ? 'preview' : 'connect')
  }
}

async function updateDatabase(action, input) {
  if (busy.value || props.browser) return
  busy.value = action
  databaseError.value = ''
  showLocalOnly.value = false
  try {
    const result = await props.request(action, input)
    if (action === 'disconnectRemoteDatabase' || result.database?.connected) {
      loadDatabase(result.database)
    }
    emit('settings', result)
  } catch (problem) {
    databaseError.value = problem.message
    showLocalOnly.value = action === 'disconnectRemoteDatabase' && Boolean(database.value?.enabled)
  } finally {
    form.password = ''
    busy.value = ''
  }
}

function confirmAction() {
  if (!dialogOpen.value) return
  if (confirmation.value === 'preview') {
    form.password = ''
  } else if (confirmation.value === 'connect') {
    updateDatabase('saveRemoteDatabase', { ...form })
  } else if (confirmation.value === 'localOnly') {
    updateDatabase('disconnectRemoteDatabase', { localOnly: true })
  } else if (!props.browser && database.value?.configured) {
    updateDatabase('disconnectRemoteDatabase')
  } else {
    loadDatabase()
    databaseError.value = ''
  }
}
</script>

<template>
  <p v-if="error" class="message error" role="alert">{{ error }}</p>
  <section class="panel setting-card">
    <div class="section-heading">
      <h2>数据库</h2>
      <Tag :type="status.color" round role="status">{{ status.label }}</Tag>
    </div>
    <p v-if="browser">可在此填写预览表单。连接测试和账单迁移在 Android 应用内进行。</p>
    <p v-else>默认使用本机 SQLite。配置远程数据库后，断网时仍可在手机上继续记账。</p>
    <form autocomplete="off" @submit.prevent="askToTest">
      <fieldset class="database-types" :disabled="Boolean(busy)">
        <legend>数据库类型</legend>
        <Button
          v-for="type in databaseTypes"
          :key="type.value"
          size="small"
          :type="form.type === type.value ? 'primary' : 'default'"
          :aria-pressed="form.type === type.value"
          @click="form.type = type.value"
        >{{ type.label }}</Button>
      </fieldset>
      <label>
        连接
        <input
          v-model.trim="form.connection"
          autocomplete="off"
          autocapitalize="off"
          spellcheck="false"
          aria-describedby="database-connection-format"
          maxlength="1024"
          :placeholder="selectedType.example"
          :disabled="Boolean(busy)"
        >
      </label>
      <small id="database-connection-format" class="connection-hint">可填主机:端口/库名、数据库 URI 或 JDBC URL。省略库名时使用 anzuo。</small>
      <label>
        用户名
        <input
          v-model.trim="form.username"
          autocomplete="off"
          autocapitalize="off"
          spellcheck="false"
          maxlength="128"
          :disabled="Boolean(busy)"
        >
      </label>
      <label>
        密码
        <input
          v-model="form.password"
          type="password"
          autocomplete="new-password"
          maxlength="256"
          :placeholder="savedPassword ? '留空时沿用已保存的密码' : ''"
          :disabled="Boolean(busy)"
        >
      </label>
      <Button
        block
        type="primary"
        native-type="submit"
        :disabled="(!browser && !settings) || Boolean(busy)"
        :loading="busy === 'saveRemoteDatabase'"
      >测试连接</Button>
    </form>
    <p v-if="!busy && (databaseError || database?.error)" class="status-text error" role="alert">
      {{ databaseError || database.error }}
    </p>
    <Button
      v-if="database?.configured || hasInput"
      block
      plain
      :disabled="Boolean(busy)"
      :loading="busy === 'disconnectRemoteDatabase'"
      @click="askDisconnect"
    >{{ database?.enabled ? '切回本机 SQLite' : '清空连接设置' }}</Button>
    <Button
      v-if="showLocalOnly"
      block
      plain
      :disabled="Boolean(busy)"
      @click="ask('localOnly')"
    >仅使用本机账单</Button>
  </section>

  <Dialog
    v-model:show="dialogOpen"
    :title="dialog?.title"
    :message="dialog?.message"
    message-align="left"
    :show-cancel-button="confirmation !== 'preview'"
    cancel-button-text="取消"
    :confirm-button-text="dialog?.button"
    confirm-button-color="var(--accent)"
    :close-on-click-overlay="false"
    :close-on-popstate="false"
    @confirm="confirmAction"
    @keydown.esc.stop.prevent="dismissOverlay"
  />
</template>

<style scoped>
.database-types {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  min-width: 0;
  margin: 0 0 2px;
  padding: 0;
  border: 0;
}
.database-types legend {
  margin-bottom: 4px;
  padding: 0;
  color: var(--muted);
  font-size: 13px;
}
.database-types .van-button {
  min-height: 42px;
  margin-top: 0;
  padding: 0 8px;
  border-radius: 11px;
  font-size: 13px;
}
.connection-hint {
  color: var(--muted);
  font-size: 12px;
  line-height: 1.45;
}
</style>
