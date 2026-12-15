<script setup>
import { computed } from 'vue'
import { Button, Empty, Field, Tag } from 'vant'
import ImageLayer from './ImageLayer.vue'

const props = defineProps({
  bill: { type: Object, default: null },
  period: { type: String, default: 'DAY' },
  notes: { type: Object, required: true },
  error: { type: String, default: '' },
  browser: Boolean,
  calendarOpen: Boolean,
  imageLayers: { type: Object, required: true },
})
const emit = defineEmits(['period', 'date', 'calendar', 'more', 'note-input', 'note-save', 'edit', 'budget', 'permission'])
const periods = [['DAY', '日'], ['WEEK', '周'], ['MONTH', '月'], ['YEAR', '年']]

const grouped = computed(() => {
  const groups = []
  for (const expense of props.bill?.expenses ?? []) {
    const previous = groups[groups.length - 1]
    if (previous?.day === expense.day) previous.entries.push(expense)
    else groups.push({ day: expense.day, entries: [expense] })
  }
  return groups
})

const periodLabel = computed(() => {
  const bill = props.bill
  if (!bill) return ''
  const [year, month] = bill.start.split('-')
  if (props.period === 'YEAR') return year + '年'
  if (props.period === 'MONTH') return year + '年' + Number(month) + '月'
  if (props.period === 'WEEK') {
    const end = bill.end.startsWith(year + '-') ? bill.end.slice(5) : bill.end
    return (bill.start + '–' + end).replace(/-/g, '/')
  }
  return dateLabel(bill.start)
})

function dateLabel(value) {
  const [year, month, day] = value.split('-')
  return year + '年' + Number(month) + '月' + Number(day) + '日'
}

function finishNote(event) {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  event.target.blur()
}
</script>

<template>
  <p v-if="error" class="message error" role="alert">{{ error }}</p>
  <p v-if="!bill && !error" class="message loading" role="status">正在读取账单…</p>
  <template v-if="bill">
    <nav class="periods" aria-label="账单周期">
      <button
        v-for="[value, label] in periods"
        :key="value"
        type="button"
        :class="{ selected: period === value }"
        :aria-pressed="period === value"
        @click="emit('period', value)"
      >{{ label }}</button>
    </nav>
    <div class="date-navigation">
      <Button
        class="date-step"
        icon="arrow-left"
        aria-label="上一时段"
        :disabled="!bill.previous"
        @click="emit('date', bill.previous)"
      />
      <Button
        class="date-trigger"
        :class="{ 'date-trigger--week': period === 'WEEK' }"
        icon="calendar-o"
        aria-haspopup="dialog"
        :aria-expanded="calendarOpen"
        :aria-label="'选择账单日期，当前为' + periodLabel"
        @click="emit('calendar')"
      >{{ periodLabel }}</Button>
      <Button
        class="date-step"
        icon="arrow"
        aria-label="下一时段"
        :disabled="!bill.next"
        @click="emit('date', bill.next)"
      />
    </div>
    <section class="summary" :class="{ 'has-image': imageLayers.summary.image }">
      <ImageLayer :layer="imageLayers.summary" />
      <div class="summary-content">
        <h2>累计支出</h2>
        <strong>{{ bill.total }}</strong>
        <p>{{ bill.count }} 笔支出</p>
      </div>
    </section>

    <section class="panel budget">
      <div class="section-heading">
        <h2>今日限额</h2>
        <Tag v-if="bill.budgetReached" type="danger" round>已达限额</Tag>
        <Button v-else-if="!bill.budgetEnabled" size="small" plain @click="emit('budget')">设置限额</Button>
      </div>
      <template v-if="bill.budgetEnabled">
        <p>{{ bill.budgetSpent }} / {{ bill.budgetLimit }}</p>
        <progress aria-label="今日限额使用进度" :value="bill.budgetPercent" max="100"></progress>
      </template>
      <p v-else>未设置每日限额</p>
    </section>
    <Button
      v-if="!browser && !bill.listenerAllowed"
      class="permission-entry"
      block
      plain
      icon="bell"
      @click="emit('permission')"
    >开启微信和支付宝自动记账</Button>

    <section class="details">
      <div class="details-heading">
        <h2>账单明细</h2>
        <span class="count-pill" aria-hidden="true">{{ bill.count }}</span>
      </div>
      <Empty v-if="!bill.count" image="search" description="这个时段没有支出记录" />
      <div v-for="group in grouped" :key="group.day">
        <h3 v-if="period !== 'DAY'">{{ dateLabel(group.day) }}</h3>
        <article
          v-for="expense in group.entries"
          :key="expense.id"
          class="panel expense"
          :class="{ 'expense-image-shade': imageLayers.list.image }"
        >
          <ImageLayer v-if="imageLayers.list.image" :layer="imageLayers.list" />
          <div class="expense-content">
            <strong class="expense-amount">{{ expense.amount }}</strong>
            <Field
              class="expense-note"
              label="用途"
              label-class="visually-hidden"
              placeholder="添加用途"
              maxlength="120"
              enterkeyhint="done"
              :border="false"
              :model-value="notes[expense.id] ?? expense.note"
              @update:model-value="emit('note-input', expense, $event)"
              @blur="emit('note-save', expense)"
              @keydown.enter="finishNote"
            />
            <p class="expense-meta">
              <span>{{ expense.merchant ? expense.merchant + ' · ' : '' }}{{ expense.source }}</span>
              <time :datetime="expense.day + 'T' + expense.time">{{ expense.time }}</time>
            </p>
            <Button class="expense-edit" round size="small" icon="edit" @click="emit('edit', expense)">编辑</Button>
          </div>
        </article>
      </div>
      <Button v-if="bill.count > bill.expenses.length" plain block @click="emit('more')">加载更多</Button>
    </section>
  </template>
</template>
