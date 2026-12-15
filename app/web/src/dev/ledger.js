import { dateText, earliestLedgerDate as earliest, parseAmount } from '../ledger-format.js'

const expensesKey = 'anzuo-preview-expenses'
const samplesKey = 'anzuo-preview-samples-added'
const budgetKey = 'anzuo-preview-budget-cents'
const defaultBudgetCents = 4000
const money = new Intl.NumberFormat('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const clock = new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
const sources = { WECHAT: '微信支付', ALIPAY: '支付宝', MANUAL: '手动' }
const previewSamples = [
  { daysAgo: 0, time: [8, 10], amountCents: 650, merchant: '社区早餐铺', note: '早餐', source: 'WECHAT' },
  { daysAgo: 0, time: [12, 15], amountCents: 1600, merchant: '巷口面馆', note: '午餐', source: 'ALIPAY' },
  { daysAgo: 0, time: [15, 20], amountCents: 600, merchant: '便利店', note: '饮料', source: 'MANUAL' },
  { daysAgo: 1, time: [18, 35], amountCents: 3680, merchant: '邻里超市', note: '买菜', source: 'WECHAT' },
  { daysAgo: 2, time: [9, 30], amountCents: 1190, merchant: '街角咖啡', note: '咖啡', source: 'ALIPAY' },
  { daysAgo: 3, time: [19, 10], amountCents: 2800, merchant: '家常小馆', note: '晚餐', source: 'WECHAT' },
  { daysAgo: 5, time: [17, 45], amountCents: 2000, merchant: '地铁站', note: '交通充值', source: 'ALIPAY' },
  { daysAgo: 6, time: [16, 30], amountCents: 5420, merchant: '社区书店', note: '买书', source: 'MANUAL' },
]

function formatMoney(cents) {
  return '¥' + money.format(cents / 100)
}

function addDays(date, count) {
  const result = new Date(date)
  result.setDate(result.getDate() + count)
  return result
}

function seedPreviewExpenses() {
  if (sessionStorage.getItem(samplesKey)) return

  const today = new Date()
  const expenses = JSON.parse(sessionStorage.getItem(expensesKey) ?? '[]')
  const existingIds = new Set(expenses.map(expense => expense.id))
  const samples = previewSamples.map(({ daysAgo, time, ...expense }, index) => ({
    ...expense,
    id: 'preview-sample-' + (index + 1),
    occurredAt: addDays(today, -daysAgo).setHours(...time, 0, 0),
  }))
  expenses.push(...samples.filter(sample => !existingIds.has(sample.id)))
  sessionStorage.setItem(expensesKey, JSON.stringify(expenses))
  sessionStorage.setItem(samplesKey, '1')
}

function readBudgetCents() {
  return Number(sessionStorage.getItem(budgetKey) ?? defaultBudgetCents)
}

function budgetSettings(cents) {
  return { budgetInput: cents > 0 ? (cents / 100).toFixed(2) : '' }
}

function dateRange(date, period) {
  const day = new Date(date + 'T00:00:00')
  if (period === 'WEEK') {
    const start = addDays(day, -((day.getDay() + 6) % 7))
    return [start, addDays(start, 7)]
  }
  if (period === 'MONTH') {
    return [new Date(day.getFullYear(), day.getMonth(), 1), new Date(day.getFullYear(), day.getMonth() + 1, 1)]
  }
  if (period === 'YEAR') {
    return [new Date(day.getFullYear(), 0, 1), new Date(day.getFullYear() + 1, 0, 1)]
  }
  return [day, addDays(day, 1)]
}

function readBill(expenses, { period, date, limit }, budgetCents) {
  const today = dateText(new Date())
  const selected = date || today
  const [start, end] = dateRange(selected, period)
  const entries = expenses
    .filter(expense => expense.occurredAt >= +start && expense.occurredAt < +end)
    .sort((first, second) => second.occurredAt - first.occurredAt || first.id.localeCompare(second.id))
  const previous = dateText(addDays(start, -1))
  const next = dateText(end)
  const [todayStart, todayEnd] = dateRange(today, 'DAY').map(Number)
  const todayCents = expenses.reduce((sum, expense) => {
    return expense.occurredAt >= todayStart && expense.occurredAt < todayEnd ? sum + expense.amountCents : sum
  }, 0)
  const budgetEnabled = budgetCents > 0
  return {
    today, date: selected,
    start: dateText(start), end: dateText(addDays(end, -1)),
    previous: previous >= earliest ? previous : null,
    next: next <= today ? next : null,
    total: formatMoney(entries.reduce((sum, expense) => sum + expense.amountCents, 0)),
    count: entries.length,
    budgetEnabled,
    budgetSpent: formatMoney(todayCents),
    budgetLimit: formatMoney(budgetCents),
    budgetReached: budgetEnabled && todayCents >= budgetCents,
    budgetPercent: budgetEnabled ? Math.min(100, Math.floor(100 * todayCents / budgetCents)) : 0,
    expenses: entries.slice(0, limit).map(expense => {
      const time = new Date(expense.occurredAt)
      return {
        id: expense.id, merchant: expense.merchant, note: expense.note, source: sources[expense.source],
        amount: formatMoney(expense.amountCents), amountInput: (expense.amountCents / 100).toFixed(2),
        day: dateText(time), time: clock.format(time),
      }
    }),
  }
}

function readTrend(expenses) {
  const today = new Date()
  const totals = new Map()
  for (const expense of expenses) {
    const day = dateText(new Date(expense.occurredAt))
    totals.set(day, (totals.get(day) ?? 0) + expense.amountCents)
  }
  const days = []
  for (let offset = 6; offset >= 0; offset -= 1) {
    const date = dateText(addDays(today, -offset))
    const amountCents = totals.get(date) ?? 0
    days.push({ date, amountCents, total: formatMoney(amountCents) })
  }
  return { days }
}

function expenseDetails(input, existing) {
  const time = existing ? new Date(existing.occurredAt) : new Date()
  const day = new Date(input.date + 'T00:00:00')
  if (input.date < earliest || input.date > dateText(new Date()) || dateText(day) !== input.date) {
    throw new Error('请选择有效的消费日期')
  }
  time.setFullYear(day.getFullYear(), day.getMonth(), day.getDate())
  return {
    amountCents: parseAmount(input.amount), merchant: input.merchant.trim(), note: input.note.trim(),
    source: existing?.source ?? 'MANUAL', occurredAt: time.getTime(),
  }
}

export function connectBrowserLedger() {
  seedPreviewExpenses()

  return async (action, input = {}) => {
    const expenses = JSON.parse(sessionStorage.getItem(expensesKey) ?? '[]')
    switch (action) {
      case 'bill':
        return readBill(expenses, input, readBudgetCents())
      case 'trend':
        return readTrend(expenses)
      case 'settings':
        return budgetSettings(readBudgetCents())
      case 'saveBudget': {
        const amount = input.amount.trim()
        const budgetCents = amount ? parseAmount(amount) : 0
        sessionStorage.setItem(budgetKey, String(budgetCents))
        return budgetSettings(budgetCents)
      }
      case 'saveExpense':
      case 'saveNote':
      case 'deleteExpense': {
        const index = expenses.findIndex(expense => expense.id === input.id)
        if (index < 0 && (action !== 'saveExpense' || input.id)) throw new Error('这笔记录已不存在')

        if (action === 'deleteExpense') {
          expenses.splice(index, 1)
        } else if (action === 'saveNote') {
          expenses[index].note = input.note.trim()
        } else {
          const expense = { id: input.id || crypto.randomUUID(), ...expenseDetails(input, expenses[index]) }
          if (index < 0) expenses.push(expense)
          else expenses[index] = expense
        }
        sessionStorage.setItem(expensesKey, JSON.stringify(expenses))
        return
      }
      default:
        throw new Error('浏览器预览不支持此操作')
    }
  }
}
