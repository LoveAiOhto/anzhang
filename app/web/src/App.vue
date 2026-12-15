<script setup>
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ActionSheet, Button, Calendar, Field, Form, Icon, NavBar, Popup, Tabbar, TabbarItem } from 'vant'
import 'vant/lib/index.css'
import { connectLedger } from './ledger'
import { dateText, earliestLedgerDate, parseAmount } from './ledger-format'
import AppearancePage from './AppearancePage.vue'
import ImageLayer from './ImageLayer.vue'
import BillPage from './BillPage.vue'
import TrendPage from './TrendPage.vue'
import SettingsHub from './SettingsHub.vue'
import NotificationsPage from './NotificationsPage.vue'
import DataSettingsPage from './DataSettingsPage.vue'
import { useAppearance } from './appearance'

const props = defineProps({
  browser: Boolean,
  connect: { type: Function, default: connectLedger },
})

const pages = [
  { name: 'bill', title: '账单' },
  { name: 'trends', title: '趋势' },
  { name: 'settings', title: '设置' },
  { name: 'appearance', title: '外观与图片', parent: 'settings' },
  { name: 'notifications', title: '提醒与限额', parent: 'settings' },
  { name: 'data', title: '数据连接', parent: 'settings' },
]
const settingsPages = new Set(['settings', 'appearance', 'notifications', 'data'])
const footerPages = new Set(['bill', 'trends'])
const page = ref('bill')
const mountedPages = reactive(new Set(['bill']))
const motion = ref(null)
const footerPage = computed(() => footerPages.has(page.value) ? page.value : motion.value?.from)
const footerMoves = computed(() => motion.value && !(footerPages.has(motion.value.from) && footerPages.has(motion.value.to)))
let navigationPending = false
let motionTimer
let call

const appearancePage = ref(null)
const appearanceState = useAppearance({ browser: props.browser, call: request })
const { appearanceStyle, surfaceClass, imageLayers } = appearanceState

const pageSize = 40
const period = ref('DAY')
const date = ref('')
const limit = ref(pageSize)
const bill = ref(null)
const calendarOpen = ref(false)
const calendarTarget = ref('bill')
const calendarDate = ref(null)
const calendarMin = new Date(earliestLedgerDate + 'T00:00:00')
const calendarMax = computed(() => bill.value ? new Date(bill.value.today + 'T00:00:00') : new Date())
const trend = ref(null)
const chartPickerOpen = ref(false)
const chartType = ref('bar')
const chartChoices = [
  { name: '柱状图', type: 'bar' },
  { name: '折线图', type: 'line' },
  { name: '饼图', type: 'pie' },
]
const chartActions = computed(() => chartChoices.map(choice => ({
  ...choice,
  icon: chartType.value === choice.type ? 'success' : undefined,
  color: chartType.value === choice.type ? 'var(--accent)' : undefined,
})))
const settings = ref(null)
const billError = ref('')
const trendError = ref('')
const settingsError = ref('')
const actionError = ref('')
const notes = reactive({})
const pendingNotes = new Map()
let billRequest = 0
let trendRequest = 0
let settingsRequest = 0

const editorOpen = ref(false)
const confirmDelete = ref(false)
const editorBusy = ref(false)
const editorError = ref('')
const editorFieldErrors = reactive({ amount: '', date: '' })
const form = reactive({ id: '', amount: '', date: '', merchant: '', note: '' })
const amountRules = [
  { required: true, formatter: value => value.trim(), message: '请输入金额' },
  {
    validator(value) {
      try {
        parseAmount(value)
        return true
      } catch (problem) {
        return problem.message
      }
    },
  },
]
const dateRules = [{ required: true, message: '请选择消费日期' }]

const dataLabel = computed(() => {
  if (props.browser) return '浏览器本地账本'
  return bill.value?.syncLabel ?? '本机 SQLite'
})

async function request(action, input) {
  if (!call) throw new Error('账本正在初始化，请稍后重试')
  return call(action, input)
}

function screenClasses(name) {
  const current = page.value === name
  const leaving = motion.value?.from === name
  return [
    { 'is-current': current, 'is-leaving': leaving, 'is-moving': Boolean(motion.value) },
    motion.value && (current || leaving)
      ? 'screen-' + (leaving ? 'leave-' : 'enter-') + motion.value.direction
      : '',
  ]
}

function endMotion() {
  if (!motion.value) return
  clearTimeout(motionTimer)
  const { from, to } = motion.value
  motion.value = null
  if (!props.browser && settingsPages.has(from) && !settingsPages.has(to)) {
    request('protectSettings', { enabled: false }).catch(problem => { actionError.value = problem.message })
  }
}

function onScreenAnimationEnd(event, name) {
  if (event.target === event.currentTarget && motion.value?.to === name) endMotion()
}

async function navigate(to, direction = 'forward') {
  const from = page.value
  if (from === to || navigationPending || motion.value) return
  navigationPending = true
  document.activeElement?.blur()
  actionError.value = ''
  try {
    if (!props.browser && settingsPages.has(to) && !settingsPages.has(from)) {
      await request('protectSettings', { enabled: true })
    }
    mountedPages.add(to)
    motion.value = { from, to, direction }
    page.value = to
    motionTimer = setTimeout(endMotion, matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 360)
    if (to === 'trends') refreshTrend()
    if (settingsPages.has(to)) refreshSettings()
  } catch (problem) {
    actionError.value = problem.message
  } finally {
    navigationPending = false
  }
}

function goBack(exitOnHome = false) {
  if (motion.value || navigationPending) return
  if (calendarOpen.value) {
    calendarOpen.value = false
    return
  }
  if (chartPickerOpen.value) {
    chartPickerOpen.value = false
    return
  }
  if (editorOpen.value) {
    if (!editorBusy.value) {
      if (confirmDelete.value) confirmDelete.value = false
      else editorOpen.value = false
    }
    return
  }
  const appearanceOverlay = Array.isArray(appearancePage.value)
    ? appearancePage.value.find(Boolean)
    : appearancePage.value
  if (page.value === 'appearance' && appearanceOverlay?.dismissOverlay?.()) return
  if (page.value === 'data' && dataView()?.dismissOverlay?.()) return
  if (page.value !== 'bill') {
    navigate(pages.find(screen => screen.name === page.value)?.parent ?? 'bill', 'back')
  } else if (exitOnHome && !props.browser) {
    systemAction('exit')
  }
}

function openPrimary(name) {
  navigate(name, name === 'bill' || (name === 'trends' && page.value === 'settings') ? 'back' : 'forward')
}

function openData() {
  if (page.value === 'bill' || page.value === 'trends') navigate('data')
}

async function refreshBill() {
  if (!call) return
  const version = ++billRequest
  try {
    const result = await request('bill', { period: period.value, date: date.value, limit: limit.value })
    if (version !== billRequest) return
    bill.value = result
    billError.value = ''
    const visible = new Set(result.expenses.map(expense => expense.id))
    for (const id of Object.keys(notes)) {
      if (!visible.has(id) && !pendingNotes.has(id)) delete notes[id]
    }
  } catch (problem) {
    if (version === billRequest) billError.value = problem.message
  }
}

async function refreshTrend() {
  if (!call) return
  const version = ++trendRequest
  try {
    const result = await request('trend')
    if (version !== trendRequest) return
    trend.value = result
    trendError.value = ''
  } catch (problem) {
    if (version === trendRequest) trendError.value = problem.message
  }
}

async function refreshSettings() {
  if (!call) return
  const version = ++settingsRequest
  try {
    const result = await request('settings')
    if (version !== settingsRequest) return
    settings.value = result
    settingsError.value = ''
  } catch (problem) {
    if (version === settingsRequest) settingsError.value = problem.message
  }
}

function applySettings(result) {
  settingsRequest += 1
  settings.value = result
  settingsError.value = ''
  if (props.browser) refreshBill()
}

function handleEvent(event) {
  if (event === 'changed') {
    refreshBill()
    if (page.value === 'trends') refreshTrend()
    if (settingsPages.has(page.value)) refreshSettings()
  } else if (event === 'pause') {
    document.activeElement?.blur()
    dataView()?.clearCredentials?.()
  } else if (event === 'back') {
    goBack(true)
  }
}

const dataPage = ref(null)

function dataView() {
  return Array.isArray(dataPage.value) ? dataPage.value.find(Boolean) : dataPage.value
}

onMounted(async () => {
  try {
    call = await props.connect(handleEvent)
    await refreshBill()
    if (page.value === 'trends') refreshTrend()
    if (settingsPages.has(page.value)) refreshSettings()
  } catch (problem) {
    billError.value = problem.message
  }
})

onUnmounted(() => clearTimeout(motionTimer))

function changePeriod(value) {
  if (period.value === value) return
  document.activeElement?.blur()
  period.value = value
  limit.value = pageSize
  actionError.value = ''
  refreshBill()
}

async function selectDate(value) {
  if (!value || !bill.value) return
  document.activeElement?.blur()
  date.value = value === bill.value.today ? '' : value
  limit.value = pageSize
  actionError.value = ''
  await refreshBill()
}

function openCalendar(target) {
  if (!bill.value || editorBusy.value) return
  const selected = target === 'expense' ? form.date : bill.value.date
  calendarDate.value = new Date((selected || bill.value.today) + 'T00:00:00')
  calendarTarget.value = target
  calendarOpen.value = true
}

function formatCalendarDay(day) {
  if (day.date && dateText(day.date) === bill.value?.today) {
    day.className = 'calendar-today'
    day.bottomInfo = '今天'
  }
  return day
}

function confirmCalendar(day) {
  const selected = dateText(day)
  calendarOpen.value = false
  if (calendarTarget.value === 'expense') {
    form.date = selected
    editorFieldErrors.date = ''
  } else {
    selectDate(selected)
  }
}

async function openTrendDay(value) {
  if (!bill.value || motion.value) return
  period.value = 'DAY'
  selectDate(value)
  await navigate('bill', 'back')
}

function showMore() {
  limit.value += pageSize
  refreshBill()
}

function updateNote(expense, value) {
  notes[expense.id] = value
}

async function saveNote(expense) {
  const original = notes[expense.id]
  const previous = pendingNotes.get(expense.id)
  if (original === undefined || previous?.text === original) return
  const note = original.trim()
  if (note === expense.note && !previous) {
    delete notes[expense.id]
    return
  }
  const saving = { text: original }
  pendingNotes.set(expense.id, saving)
  try {
    await request('saveNote', { id: expense.id, note })
    if (pendingNotes.get(expense.id) === saving && notes[expense.id] === original) {
      await refreshBill()
      if (pendingNotes.get(expense.id) === saving && notes[expense.id] === original) delete notes[expense.id]
    }
  } catch (problem) {
    actionError.value = problem.message
  } finally {
    if (pendingNotes.get(expense.id) === saving) pendingNotes.delete(expense.id)
  }
}

function openEditor(expense) {
  if (!bill.value || motion.value) return
  Object.assign(form, {
    id: expense?.id ?? '',
    amount: expense?.amountInput ?? '',
    date: expense?.day ?? bill.value.date,
    merchant: expense?.merchant ?? '',
    note: expense ? notes[expense.id] ?? expense.note : '',
  })
  actionError.value = ''
  editorError.value = ''
  Object.assign(editorFieldErrors, { amount: '', date: '' })
  confirmDelete.value = false
  editorOpen.value = true
}

function onEditorFailed({ errors }) {
  editorError.value = ''
  for (const name of ['amount', 'date']) {
    editorFieldErrors[name] = errors.find(error => error.name === name)?.message ?? ''
  }
  if (editorFieldErrors.amount && !form.amount.trim()) form.amount = ''
}

async function saveExpense() {
  if (editorBusy.value) return
  editorBusy.value = true
  editorError.value = ''
  try {
    const original = bill.value.expenses.find(expense => expense.id === form.id)
    await request('saveExpense', { ...form })
    if (form.id) delete notes[form.id]
    if (!original || form.date !== original.day) await selectDate(form.date)
    else await refreshBill()
    editorOpen.value = false
  } catch (problem) {
    editorError.value = problem.message
  } finally {
    editorBusy.value = false
  }
}

async function deleteExpense() {
  if (editorBusy.value) return
  editorBusy.value = true
  editorError.value = ''
  try {
    await request('deleteExpense', { id: form.id })
    delete notes[form.id]
    await refreshBill()
    editorOpen.value = false
  } catch (problem) {
    editorError.value = problem.message
  } finally {
    editorBusy.value = false
  }
}

async function systemAction(action) {
  try {
    await request(action)
  } catch (problem) {
    actionError.value = problem.message
  }
}
</script>

<template>
  <div class="app-shell" :class="surfaceClass" :style="appearanceStyle">
    <template v-for="screen in pages" :key="screen.name">
      <section
        v-if="mountedPages.has(screen.name)"
        class="app-screen"
        :class="screenClasses(screen.name)"
        :data-footer="footerPages.has(screen.name) || undefined"
        :aria-hidden="page !== screen.name"
        :inert="page !== screen.name"
        :data-screen="screen.name"
        @animationend="onScreenAnimationEnd($event, screen.name)"
      >
        <ImageLayer
          v-if="page === screen.name || motion?.from === screen.name"
          class="screen-image"
          :layer="imageLayers.background"
        />

        <header v-if="screen.name === 'bill'" class="app-header">
          <div class="screen-width header-inner">
            <div class="brand">
              <span class="brand-icon"><Icon name="balance-list-o" /></span>
              <h1>安账</h1>
            </div>
            <Button
              class="data-chip"
              :class="{ 'data-chip--connected': bill?.databaseConnected }"
              plain
              round
              size="small"
              @click="openData"
            >
              <span class="data-dot" aria-hidden="true" />{{ dataLabel }}
            </Button>
          </div>
        </header>
        <header v-else-if="screen.name !== 'appearance'" class="app-header">
          <div class="screen-width">
            <NavBar :title="screen.title" left-arrow aria-label="返回" :border="false" @click-left="goBack()">
              <template #left><Icon name="arrow-left" aria-label="返回" size="21" /></template>
            </NavBar>
          </div>
        </header>

        <main class="screen-scroll">
          <div class="screen-width screen-content" :class="{ 'appearance-host': screen.name === 'appearance' }">
            <BillPage
              v-if="screen.name === 'bill'"
              :bill="bill"
              :period="period"
              :notes="notes"
              :error="actionError || billError"
              :browser="browser"
              :calendar-open="calendarOpen && calendarTarget === 'bill'"
              :image-layers="imageLayers"
              @period="changePeriod"
              @date="selectDate"
              @calendar="openCalendar('bill')"
              @more="showMore"
              @note-input="updateNote"
              @note-save="saveNote"
              @edit="openEditor"
              @permission="systemAction('access')"
              @budget="navigate('notifications')"
            />
            <TrendPage
              v-else-if="screen.name === 'trends'"
              :trend="trend"
              :error="trendError"
              :chart-type="chartType"
              :active="page === 'trends' && !motion"
              :theme="appearanceStyle"
              @day="openTrendDay"
            />
            <SettingsHub
              v-else-if="screen.name === 'settings'"
              :browser="browser"
              :settings="settings"
              :data-label="dataLabel"
              :error="settingsError"
              @open="navigate"
            />
            <AppearancePage
              v-else-if="screen.name === 'appearance'"
              ref="appearancePage"
              :appearance-state="appearanceState"
              @close="goBack()"
            />
            <NotificationsPage
              v-else-if="screen.name === 'notifications'"
              :browser="browser"
              :active="page === screen.name"
              :settings="settings"
              :error="settingsError"
              :request="request"
              @settings="applySettings"
            />
            <DataSettingsPage
              v-else-if="screen.name === 'data'"
              ref="dataPage"
              :active="page === screen.name"
              :browser="browser"
              :settings="settings"
              :error="settingsError"
              :request="request"
              @settings="applySettings"
            />
          </div>
        </main>
      </section>
    </template>

    <footer
      v-if="footerPages.has(footerPage)"
      class="app-footer"
      :class="footerMoves ? screenClasses(footerPage) : { 'is-moving': motion }"
      :inert="Boolean(motion)"
    >
      <div class="screen-width footer-inner">
        <Tabbar :model-value="footerPage" :fixed="false" :border="false" @change="openPrimary">
          <TabbarItem name="bill" icon="balance-list-o">账单</TabbarItem>
          <TabbarItem name="trends" icon="chart-trending-o">趋势</TabbarItem>
          <TabbarItem name="settings" icon="setting-o">设置</TabbarItem>
        </Tabbar>
        <Button
          type="primary"
          round
          :icon="footerPage === 'bill' ? 'plus' : 'chart-trending-o'"
          :disabled="footerPage === 'bill' && !bill"
          @click="footerPage === 'bill' ? openEditor() : chartPickerOpen = true"
        >{{ footerPage === 'bill' ? '记一笔' : '选择图' }}</Button>
      </div>
    </footer>

    <ActionSheet
      v-model:show="chartPickerOpen"
      title="选择图表"
      cancel-text="取消"
      :actions="chartActions"
      :close-on-popstate="false"
      close-on-click-action
      @select="chartType = $event.type"
    />

    <Popup
      v-model:show="editorOpen"
      class="editor-sheet"
      position="bottom"
      round
      :close-on-click-overlay="!editorBusy"
      :close-on-popstate="false"
    >
      <div class="editor-body" role="dialog" aria-modal="true" aria-labelledby="editor-title">
        <template v-if="!confirmDelete">
          <div class="sheet-heading">
            <h2 id="editor-title">{{ form.id ? '编辑账单' : '记一笔' }}</h2>
            <Button plain icon="cross" aria-label="关闭" :disabled="editorBusy" @click="editorOpen = false" />
          </div>
          <Form
            class="editor-form"
            label-align="top"
            required="auto"
            validate-trigger="onSubmit"
            :show-error-message="false"
            :disabled="editorBusy"
            @failed="onEditorFailed"
            @submit="saveExpense"
          >
            <Field
              id="expense-amount"
              v-model="form.amount"
              name="amount"
              label="金额（元）"
              inputmode="decimal"
              maxlength="15"
              :border="false"
              :rules="amountRules"
              :error="Boolean(editorFieldErrors.amount)"
              :placeholder="editorFieldErrors.amount || '0.00'"
              @update:model-value="editorFieldErrors.amount = ''"
            >
              <template v-if="editorFieldErrors.amount && form.amount.trim()" #button>
                <span class="editor-field-hint">{{ editorFieldErrors.amount }}</span>
              </template>
            </Field>
            <Field
              id="expense-note"
              v-model="form.note"
              label="用途（选填）"
              placeholder="填写用途"
              maxlength="120"
              :border="false"
            />
            <Field
              id="expense-merchant"
              v-model="form.merchant"
              label="消费对象（选填）"
              placeholder="填写消费对象"
              maxlength="120"
              :border="false"
            />
            <Field
              id="expense-date"
              :model-value="form.date"
              name="date"
              label="消费日期"
              :border="false"
              :rules="dateRules"
              :error="Boolean(editorFieldErrors.date)"
            >
              <template #input>
                <button
                  id="expense-date"
                  class="editor-date-trigger"
                  type="button"
                  aria-haspopup="dialog"
                  :aria-expanded="calendarOpen && calendarTarget === 'expense'"
                  :disabled="editorBusy"
                  @click="openCalendar('expense')"
                >
                  <span :class="{ 'editor-date-placeholder': !form.date }">
                    {{ form.date || editorFieldErrors.date || '选择消费日期' }}
                  </span>
                  <Icon name="calendar-o" />
                </button>
              </template>
            </Field>
            <p v-if="editorFieldErrors.amount || editorFieldErrors.date" class="visually-hidden" role="alert">
              {{ editorFieldErrors.amount || editorFieldErrors.date }}
            </p>
            <p v-if="editorError" class="form-error" role="alert">{{ editorError }}</p>
            <div class="editor-actions">
              <Button v-if="form.id" type="danger" plain :disabled="editorBusy" @click="confirmDelete = true">删除</Button>
              <Button type="primary" native-type="submit" :loading="editorBusy">保存账单</Button>
            </div>
          </Form>
        </template>
        <template v-else>
          <div class="sheet-heading"><h2 id="editor-title">删除这笔账单？</h2></div>
          <p class="delete-detail">¥{{ form.amount }}<span v-if="form.note"> · {{ form.note }}</span></p>
          <p v-if="editorError" class="form-error" role="alert">{{ editorError }}</p>
          <div class="editor-actions">
            <Button plain :disabled="editorBusy" @click="confirmDelete = false">取消</Button>
            <Button type="danger" :loading="editorBusy" @click="deleteExpense">确认删除</Button>
          </div>
        </template>
      </div>
    </Popup>

    <Calendar
      v-model:show="calendarOpen"
      class="ledger-calendar"
      :title="calendarTarget === 'expense' ? '选择消费日期' : '选择账单日期'"
      :min-date="calendarMin"
      :max-date="calendarMax"
      :default-date="calendarDate"
      :formatter="formatCalendarDay"
      :first-day-of-week="1"
      :show-mark="false"
      :close-on-popstate="false"
      switch-mode="year-month"
      @confirm="confirmCalendar"
      @keydown.esc.stop.prevent="calendarOpen = false"
    />
  </div>
</template>
